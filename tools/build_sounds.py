"""Rebuild the app sounds with nix develop -c python -I tools/build_sounds.py."""

import subprocess
from pathlib import Path

import numpy as np

RATE = 48000
G = 49.0  # G1 in Hz
TAU = 2 * np.pi
OUTPUT = Path(__file__).resolve().parents[1] / "app/src/main/assets/klang"


def clock(duration):
    return np.arange(round(duration * RATE)) / RATE


def ramp(t, duration):
    return np.sin(np.clip(t / duration, 0, 1) * np.pi / 2) ** 2


def pulse(t, attack, decay):
    return (1 - np.exp(-t / attack)) * np.exp(-t / decay)


def pan(x, pos=0):
    return np.column_stack((x * np.sqrt(1 - pos), x * np.sqrt(1 + pos)))


def add(track, start, x):
    offset = round(start * RATE)
    n = min(len(x), len(track) - offset)
    track[offset:offset + n] += x[:n]


def noise(rng, t, low, high):
    f = np.fft.rfftfreq(len(t), 1 / RATE)
    band = (1 - np.exp(-(f / low) ** 4)) * np.exp(-(f / high) ** 2)
    x = np.fft.irfft(np.fft.rfft(rng.normal(size=len(t))) * band, len(t))
    return x / x.std()


def wood(rng, t, pitch, decay, bite=1):
    # The box rings in clusters of unevenly spaced modes, damped fastest at the top.
    x = np.zeros_like(t)
    for ratio, level, ring in [(1, .68, 1), (1.72, .52, .66), (2.83, .4, .45), (4.52, .3, .32)]:
        env = pulse(t, .00048, decay * ring)
        for _ in range(4):
            freq = pitch * ratio * rng.uniform(.86, 1.14)
            x += level * .5 * np.sin(TAU * freq * t + rng.uniform(-2, 2)) * env
    x += .43 * noise(rng, t, pitch * .64, pitch * 3) * pulse(t, .001, decay * .58)
    x += bite * noise(rng, t, 870, 4700) * pulse(t, .00032, .002)
    return x


def room(x, wet):
    # Same early reflections and diffusing tail for all the sounds.
    rng = np.random.default_rng(42)
    t = clock(.48)
    n = 1 << (len(x) + len(t)).bit_length()
    direct = np.fft.rfft(x.mean(axis=1), n)
    for channel, echoes in enumerate([[.009, .021, .034], [.013, .018, .031]]):
        h = noise(rng, t, 140, 3700) * pulse(t, .027, .072)
        h *= .37 / np.linalg.norm(h)
        for delay, gain in zip(echoes, [.55, -.34, .27]):
            h[round(delay * RATE)] += gain
        x[:, channel] += wet * np.fft.irfft(direct * np.fft.rfft(h, n), n)[:len(x)]
    return x


def leaf(seed, pitch, length):
    rng = np.random.default_rng(seed)
    t = clock(length)
    x = .61 * wood(rng, t, pitch, .006, .48)
    x += noise(rng, t, 560, 2950) * pulse(t, .0013, .006) * .66
    y = pan(x)
    add(y, rng.uniform(.005, .009), pan(.4 * wood(rng, t, 790, .004, .6), -.12))
    return room(y, .095)


def key(pitch, decay):
    t = clock(.1)
    phase = TAU * pitch * t
    tap = wood(np.random.default_rng(17), t, pitch, .007, .48)
    tone = np.sin(phase) + .31 * np.sin(phase * 2.01)
    return room(pan(tap + .81 * tone * pulse(t, .0016, decay)), .12)


def heart():
    rng = np.random.default_rng(19)
    t = clock(.58)
    x = pan(.36 * wood(rng, t, 229, .023, .44))
    add(x, .139, pan(.15 * wood(rng, t, 319, .019, .19)))
    env = pulse(t, .018, .10) + .55 * pulse(np.maximum(t - .139, 0), .033, .11)
    for ratio, level in [(2, .23), (4, .33), (6, .32), (7.5, .25), (9, .16), (12, .13)]:
        for side in [-1, 1]:
            tone = np.sin(TAU * G * ratio * (1 + side * .002) * t + rng.uniform(0, TAU))
            x += pan(tone * level * env * .59, side * .44)
    return room(x, .34)


def turn():
    rng = np.random.default_rng(4)
    t = clock(.35)
    x = pan(.75 * wood(rng, t, 510, .011, .38), -.24)
    add(x, .247, pan(wood(rng, t, 420, .012, .36), .24))
    return room(x, .16)


def release(t, seconds):
    # Round off the start of the decay so the crest has no sharp corner.
    return np.exp((.07 - np.hypot(.07, np.maximum(t, 0))) / seconds)


def bass(t, pitch, tail, light):
    bend, swell, body = (.91, .064, .75) if light else (1.52, .071, .79)
    phase = TAU * pitch * t
    rise = ramp(t + swell, swell)
    x = np.zeros_like(t)

    # Only the sub glides. TV speakers carry the higher harmonics of the chord.
    harmonics = [(2.17, .71), (1.38, .49), (1.18, .34), (.65, .31), (.28, .18)]
    for n, (level, decay) in enumerate(harmonics, 1):
        shift = bend * np.tanh(t / .073) if n == 1 else 0
        env = rise * release(t, tail * decay)
        x += level * env * np.cos(n * phase + shift + .37 * np.cos(n * 2.3))

    # Short, unevenly spaced resonances give the bass some weight as it arrives.
    for ratio, level, decay in [
        (.87, .86, .27), (1.48, .65, .14), (1.92, .76, .14), (2.21, .48, .12),
        (2.91, .73, .11), (3.16, .65, .094), (4.13, .37, .09), (5.16, .31, .079), (6.33, .16, .075),
    ]:
        env = rise * release(t, tail * decay * .74)
        x += body * level * env * np.sin(ratio * phase + 1.22 * np.sin(12 * ratio) + .43)

    if light:
        crest = 1 + .21 * np.exp(-(t / .066) ** 2)
    else:
        # Closely spaced low modes give the opening a deeper, less tonal onset.
        rng = np.random.default_rng(117)
        pressure = np.zeros_like(t)
        for _ in range(32):
            ratio = rng.uniform(.73, 4.4)
            pressure += np.exp(-ratio * .49) * np.cos(phase * ratio + rng.uniform(-np.pi, np.pi))
        x += 1.26 * pressure * (ramp(t + .051, .051) * release(t, .23))
        crest = 1 + .49 * np.exp(-((t + .006) / .029) ** 2)
    return pan(5.4 * np.tanh(x / 5.4) * crest)


def hall(x):
    # Add diffuse reflections to the stereo difference only, preserving the mono mix.
    t = clock(1.7)
    rng = np.random.default_rng(815)
    n = 1 << (len(x) + len(t)).bit_length()
    direct = np.fft.rfft(x.mean(axis=1), n)
    f = np.fft.rfftfreq(n, 1 / RATE)
    band = (1 - np.exp(-(f / 205) ** 4)) * np.exp(-(f / 3300) ** 2)
    h = rng.normal(size=len(t)) * ramp(t - .016, .065) * np.exp(-t / .284)
    h /= np.linalg.norm(h)
    width = np.fft.irfft(direct * band * np.fft.rfft(h, n), n)[:len(x)]
    x[:, 0] += .53 * width
    x[:, 1] -= .53 * width
    return x


def spin(light):
    # Stay under 1 MiB of decoded stereo PCM per SoundPool sample.
    stop = 2.6 if light else 2.4
    t = clock(4.14 if light else 5.36)
    s = t - stop
    root = 65.406 if light else G
    tail = .54 if light else 1
    x = bass(s, root, tail, light)

    # Integrate the animation's fourth-power curve so the pitch settles with the year.
    motion = np.maximum(1 - t / stop, 0)
    lift = s + stop / 5 * (.28 if light else .46) * motion ** 5
    cutoff = 305 + 2220 * ramp(t - .35, stop - .44)
    swell = .32 * ramp(t, .55) + .71 * ramp(t, stop - .12)
    for n, level in [
        (2, .2), (3, .19), (4, .17), (6, .19), (8, .12), (9, .093), (12, .165), (15, .105),
        (16, .074), (18, .052), (24, .039), (27, .033), (32, .022), (36, .021), (48, .018), (54, .014),
    ]:
        wave = np.cos(TAU * root * n * lift + n * 1.4 + .51 * n ** .5)
        env = np.exp(-(n * root / cutoff) ** 2) * swell * release(s, .29 * tail)
        x += pan(wave * level * env, .69 * np.sin(.88 * n))

    # The upper voices of the major chord open later and sustain beyond the bass.
    chord = .76 * ramp(s + .135, .29) * release(s - .05, .96 * tail)
    for n, level in [
        (4, .23), (5, .33), (8, .26), (10, .142), (12, .17),
        (15, .077), (20, .06), (24, .051), (30, .019),
    ]:
        wave = np.cos(TAU * root * n * s + .12 * n)
        x += pan(wave * level * chord, .61 * np.sin(2.1 * n))

    glow = ramp(s + .33, .61) * release(s - .33, .95 * tail)
    for n in [5, 6, 8, 9, 10, 12, 16, 18, 20, 24, 30]:
        phase = TAU * n * root * s
        x += pan(1.38 * np.cos(phase + n ** 1.8) * glow / n, .7 * np.sin(n))

    halo = ramp(s + .25, .79) * release(s - .34, 1.18 * tail)
    for n in [8, 10, 12, 15, 16, 20, 24, 30, 32, 40]:
        for side in [-1, 1]:
            wave = np.cos(TAU * n * root * s + .7 * side * s + 2.4 * n)
            x += pan(1.33 * wave * halo / n, side * .75)
    return hall(x)


def write(name, x, peak):
    t = np.arange(len(x)) / RATE
    fade = (ramp(t, .0005) * ramp(t[-1] - t, t[-1] * .12))[:, None]
    x = fade * (x - np.average(x, axis=0, weights=fade[:, 0]))
    x *= 10 ** (peak / 20) / np.max(np.abs(x))
    # Short Ogg pages preserve the final granule even for the 51 ms tick.
    subprocess.run([
        "ffmpeg", "-v", "error", "-y", "-f", "f32le", "-ar", str(RATE), "-ac", "2",
        "-i", "-", "-fflags", "+bitexact", "-flags:a", "+bitexact",
        "-c:a", "libvorbis", "-q:a", "9", "-page_duration", "10000", str(OUTPUT / f"{name}.ogg"),
    ], input=x.astype("<f4").tobytes(), check=True)


def main():
    OUTPUT.mkdir(parents=True, exist_ok=True)
    write("auftakt", spin(False), -3.1)
    write("ueberraschung", spin(True), -8)
    for i, pitch in enumerate([476, 444, 512, 460], 1):
        write(f"blatt-{i}", leaf(i, pitch, .049 + .002 * i), -26)
    write("auf", key(G * 9, .016), -26)
    write("zu", key(G * 8, .014), -26.5)
    write("rand", key(350, .007), -28)
    write("herz", heart(), -28)
    write("dreh", turn(), -25)


if __name__ == "__main__":
    main()
