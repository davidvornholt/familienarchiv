"""Rebuild the remote and projector sounds with nix develop -c python -I tools/build_sounds.py."""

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


def edge():
    rng = np.random.default_rng(6)
    t = clock(.19)
    x = .51 * wood(rng, t, G * 3, .023, .16)
    x += .58 * noise(rng, t, 90, 420) * pulse(t, .002, .018)
    y = pan(x)
    add(y, .033, pan(.18 * wood(rng, t, 290, .013, .21)))
    return room(y, .17)


def paper(rng, t):
    x = noise(rng, t, 200, 980) + .29 * noise(rng, t, 830, 4200)
    # Tiny creases along the moving edge.
    for _ in range(37):
        offset = rng.uniform(0, t[-1])
        x += x * rng.uniform(.15, .66) * np.exp(-abs(t - offset) / .0016)
    return x


def page(opening):
    rng = np.random.default_rng(17 if opening else 18)
    t = clock(.46 if opening else .35)
    u = t / t[-1]
    sweep = u if opening else 1 - u
    env = pulse(t, .068, .092) * ramp(t[-1] - t, .2)
    brush = paper(rng, t) * (.38 + .17 * np.sin(12 * sweep))
    x = pan(brush * env, .58 * (sweep - .5))
    x += pan(.52 * wood(rng, t, 289 if opening else 413, .021, .46))
    add(x, .014, pan(.26 * wood(rng, t, 518, .025, .35), -.22))
    if opening:
        x += pan((np.sin(TAU * 98 * t) + .43 * np.sin(TAU * 196 * t)) * pulse(t, .021, .079))
    else:
        x += pan(np.sin(TAU * G * 3 * t) * pulse(t, .013, .054) * .43)
        add(x, .184, pan(.45 * wood(rng, t, 229, .021, .41)))
    return room(x, .25)


def heart():
    rng = np.random.default_rng(19)
    t = clock(.87)
    x = pan(.36 * wood(rng, t, 229, .023, .44))
    add(x, .139, pan(.15 * wood(rng, t, 319, .019, .19)))
    env = pulse(t, .018, .16) + .55 * pulse(np.maximum(t - .139, 0), .033, .17)
    for ratio, level in [(2, .54), (4, .33), (6, .32), (7.5, .25), (9, .16), (12, .13)]:
        for side in [-1, 1]:
            tone = np.sin(TAU * G * ratio * (1 + side * .002) * t + rng.uniform(0, TAU))
            x += pan(tone * level * env * .59, side * .44)
    return room(x, .34)


def projector():
    rng = np.random.default_rng(21)
    t = clock(.84)
    x = pan(np.zeros_like(t))
    # Release the latch, raise the carrier, advance the tray and seat the next slide.
    for start, pitch, level, decay, pos in [
        (0, 734, 1.13, .021, -.16), (.014, 273, 1.37, .032, -.11),
        (.032, 428, .61, .017, .06), (.057, 890, .26, .016, .12),
        (.216, 251, .66, .021, -.14), (.239, 532, .91, .017, .07),
        (.253, 1320, .34, .018, .11), (.332, 691, .57, .012, .12),
        (.356, 394, .64, .022, -.1), (.508, 676, .34, .012, .08),
        (.539, 184, 1.83, .038, 0), (.551, 478, 1.23, .024, -.16),
        (.56, 1210, .43, .021, .14), (.582, 769, .43, .013, .13),
        (.607, 332, .26, .017, -.06),
    ]:
        add(x, start, pan(level * wood(rng, clock(.23), pitch, decay, .8), pos))
    for start, end in [(.016, .268), (.33, .55)]:
        s = clock(end - start)
        u = s / s[-1]
        teeth = TAU * (6 * u + 14 * u ** 2 - 9 * u ** 3)
        motor = np.sin(2 * teeth) + .4 * np.sin(4 * teeth)
        rail = noise(rng, s, 340, 1400) + .22 * noise(rng, s, 1260, 6200)
        friction = .65 + .22 * np.sin(teeth)
        motion = (.14 * friction * rail + .024 * motor) * ramp(s, .058) * ramp(s[-1] - s, .05)
        add(x, start, pan(motion, .12 - .24 * u))
        for i in range(1, 8):
            add(x, start + .17 * np.sqrt(i / 7), pan(.23 * wood(rng, clock(.06), 931, .011)))
    # The two springs twang faintly after the lever is released.
    s = clock(.22)
    spring = np.sin(TAU * 1840 * s) + .56 * np.sin(TAU * 2653 * s)
    for start in [.011, .243, .546]:
        add(x, start, pan(.048 * spring * pulse(s, .001, .039), -.32))
    return room(x, .28)


def flight():
    rng = np.random.default_rng(32)
    t = clock(2)
    x = pan(np.zeros_like(t))
    for low, high, peak, width, gain in [
        (76, 240, .86, .45, 1), (200, 820, .77, .39, .72),
        (790, 2740, .7, .31, .29), (2400, 6500, .83, .19, .096),
    ]:
        for pos in [-.65, .65]:
            env = np.exp(-((t - peak - pos * .14) / width) ** 2)
            env *= .58 + .42 * np.exp(-((t - .8) / .25) ** 2)
            x += pan(gain * noise(rng, t, low, high) * env, pos)
    x += pan(.078 * noise(rng, t, 180, 680) * np.exp(-t / .39))
    return room(x, .22)


def turn():
    rng = np.random.default_rng(4)
    t = clock(.38)
    u = t / .35
    air = .51 * paper(rng, t) + .36 * noise(rng, t, 83, 480)
    air += .45 * np.sin(TAU * (200 * t - 142 * t ** 2))
    x = pan(.29 * air * ramp(t, .135) * ramp(.31 - t, .18), .51 * np.sin(TAU * (u - .25)))
    x += pan(.52 * wood(rng, t, 540, .014, .51), -.26)
    add(x, .277, pan(.68 * wood(rng, t, 361, .016, .41), .22))
    return room(x, .2)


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
    write("auf", page(True), -13)
    write("zu", page(False), -16)
    write("rand", edge(), -17)
    write("herz", heart(), -16)
    write("dia", projector(), -14)
    write("flug", flight(), -17)
    write("dreh", turn(), -16)


if __name__ == "__main__":
    main()
