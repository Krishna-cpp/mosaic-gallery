# Mosaic

A photo gallery for Android that shows every photo on your phone as one giant
zoomable mosaic, oldest to newest, in an iOS Photos style. Pinch in until it's a
single picture; tap a photo to open it full screen.

- Asks once for photo access, then shows everything on the phone (no picking).
- Remembers its thumbnails, so it opens instantly after the first launch.
- Light and dark mode follow the phone's setting.
- Android 10 or newer. Photos never leave the phone.

## Getting the app onto your phone

### Option A: let GitHub build it (no computer needed)
1. Make a free account at github.com and create a new repository (any name).
2. Upload everything in this folder to it, including the hidden `.github` folder.
3. Open the repository's **Actions** tab and wait for "Build APK" to turn green (about 3-5 minutes).
4. Open **Releases** (on the repository's main page), tap **Mosaic.apk**, then open the download.
5. Android will ask you to allow installing apps from your browser: allow it, then tap **Install**.

### Option B: Android Studio
Open this folder in Android Studio, plug in your phone (USB debugging on) and press **Run**.

## Using it
- Pinch or tap to zoom; drag to move.
- The bottom bar jumps between zoom levels: Years (everything), Months, Days, All Photos.
- In a photo: swipe sideways for the next one, pinch or double-tap to zoom, swipe down or tap the back button to return.
