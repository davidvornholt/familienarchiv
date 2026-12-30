# Familienarchiv

> Built on [davidvornholt/standards](https://github.com/davidvornholt/standards).

I built this Google TV app so my family can look through decades of photos and films on the living room TV with nothing but the remote. The pictures are on a USB stick in the TV. The app needs no internet, account or server, and it never changes anything on the stick.

It opens on a band of years, and every year leads to its albums. There is also a journey from the first year to the last, a look back at this day in earlier years, a map of the places the family went to, a slideshow that moves scanned slides like a projector, and a screensaver. The app answers the remote with its own sounds, which the start page can turn off.

![The app opening: the slides of its logo turn into photos and fly outwards around the start page, which stops at the year 2026](docs/images/opening.webp)

![The map at Norway, with a row of photos below it, one for each place](docs/images/map.webp)

The photos in these pictures are free ones from [StockSnap](https://stocksnap.io), not my family's.

## Put an archive on a stick

An archive is a folder with one folder per year and one folder per album in each of them. The file names carry the dates, and the archive's HTML page (`index.html` or `medienarchiv.html`) holds the titles and descriptions.

1. Run `nix develop -c just prepare <archive folder>`. It finds faces, picks the best pictures, takes stills from the films and writes everything the app needs to a folder named `fernseher` in the archive. The originals stay as they are.
2. To choose an album's title picture by hand, add it to `fernseher/titelbilder.json` as `{"<album folder>": "<path of the picture>"}` and run the command again.
3. Some cameras don't record which way up a photo is. List photos that lie on their side in `fernseher/drehungen.json` as `{"<path of the photo>": 90}`, in degrees clockwise, and run the command again. On the TV, "Drehen" does the same for one photo, and only that TV remembers it.
4. For the map, list the places of the archive in `fernseher/orte.json`, as shown below, and run the command again. Without this file the app has no map.
5. Copy the archive folder to the stick. The app looks for `fernseher` in the stick's top folder and in the folders directly in it.

The list of places names the regions in the order in which the map goes through them. An album or film belongs to a place when one of the words in `namen` is in its title:

```json
{
  "regionen": ["Italien", "Ferne Länder"],
  "orte": [
    {"name": "Rom", "lon": 12.5, "lat": 41.9, "region": "Italien", "namen": ["Rom", "Vatikan"]},
    {"name": "Venedig", "lon": 12.33, "lat": 45.44, "region": "Italien", "namen": ["Venedig"]}
  ]
}
```

The app shows the map once the archive has pictures from at least two places.

Photos and films that somebody adds to an album folder on the stick later also show up in the app, without a new run. Recordings and PDFs need one.

## Build the HTML page

`nix develop -c just viewer <archive folder>` writes `index.html` into the archive: one page in the look of the app that opens with a double-click on any computer, without a server or the internet. It has the band of years, a search over titles, places, people and old file names, a slideshow, and every photo, film, recording and PDF in full size. Run `just prepare` first, because the page takes its title pictures, film stills and turns from `fernseher`. The titles and small previews come from the archive's existing page, `index.html` or `medienarchiv.html`, so the archive needs one already.

![The HTML page of an archive in a browser: a large photo with the family's name, and below it a search field and the band of years](docs/images/page.webp)

The page doesn't need `fernseher` afterwards, so leave that folder out of a copy that no TV reads.

## Install the app

`nix develop -c just release` builds `build/familienarchiv.apk`, signed with the key in `secrets/signing.yaml`. A TV accepts an update only when it is signed with the same key as the installed app, so the key must never change. For an update, raise `versionCode` in `app/build.gradle.kts`.

Install it with `adb install -r build/familienarchiv.apk`, or open the file on the TV from the stick with a file manager app. On its first start the app asks for access to all files, which it needs to read the stick.

## Work on it

The app is one Android view that draws everything itself, in a space of 1920 × 1080 units whatever the TV's resolution. `engine/Stage.kt` runs the scenes in `scenes/`, and `archive/` reads the stick. `nix develop -c just check` runs the formatter, Android lint and the unit tests, and `nix build .#tv-sdk` provides an Android TV emulator image.

`tools/build_sounds.py` computes the sounds and `tools/draw_logo.py` draws the logo. The HTML page is in `viewer/`, and `tools/build_viewer.py` fills it.

## Licences

The code is under the [MIT licence](LICENSE). The font is [Archivo](https://github.com/Omnibus-Type/Archivo) under the [SIL Open Font License](licenses/archivo-ofl.txt), and faces are found with [YuNet](https://github.com/opencv/opencv_zoo/tree/main/models/face_detection_yunet) under the [MIT licence](licenses/yunet-mit.txt). The map is drawn from [Natural Earth](https://www.naturalearthdata.com), which is in the public domain.
