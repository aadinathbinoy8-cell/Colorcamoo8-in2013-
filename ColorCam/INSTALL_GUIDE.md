# Color Cam – Install Guide (OnePlus 8, DerpFest, KernelSU)

You get two files:
- **ColorCam_project.zip** – the app source (this folder)
- **ColorCam_perms_module.zip** – KernelSU module (permissions + unlocks the ultrawide lens)

> Heads up: this code was written without being compiled or run on a phone.
> If the build errors out, copy the error text back to Claude and it can be fixed.

---

## Step 1 – Build the APK

### Option A (recommended): GitHub Actions, no PC needed
GitHub builds the APK for you in the cloud.

1. Make a free GitHub account and create a new **empty private repo** (e.g. `ColorCam`).
2. In Termux:
   ```
   pkg update && pkg install git unzip
   cd ~ && unzip /sdcard/Download/ColorCam_project.zip && cd ColorCam
   git init && git add . && git commit -m "init"
   git branch -M main
   git remote add origin https://github.com/YOURUSER/ColorCam.git
   git push -u origin main
   ```
   (Use a Personal Access Token as the password: GitHub > Settings > Developer settings > Tokens, "repo" scope.)
3. Open the repo in your phone browser > **Actions** tab > the "Build APK" run.
4. When it turns green (about 5 minutes), open it and download the **ColorCam-debug-apk** artifact (a zip containing `app-debug.apk`).
5. Unzip it and move `app-debug.apk` to `/sdcard/Download/`.

If the run fails, open the failed step and send the error text to Claude.

### Option B: Termux on-device build (advanced, fiddly)
Needs an ARM64 Android SDK, which Google doesn't ship.
```
pkg install openjdk-17 gradle aapt2 unzip wget
```
1. Get aarch64 build-tools (aapt2, zipalign, etc.) and the `platforms/android-34` folder
   (community builds such as Lzhiyong's "android-sdk-tools" releases), and arrange them as:
   `~/android-sdk/platforms/android-34` and `~/android-sdk/build-tools/34.0.0`
2. `echo "sdk.dir=$HOME/android-sdk" > local.properties`
3. In `gradle.properties`, uncomment the `android.aapt2FromMavenOverride` line.
4. `gradle assembleDebug`
5. `cp app/build/outputs/apk/debug/app-debug.apk /sdcard/Download/`

---

## Step 2 – Install the APK
Tap `app-debug.apk` in your file manager and allow "install unknown apps", or from Termux:
```
su -c pm install -r /sdcard/Download/app-debug.apk
```

## Step 3 – Install the module
Copy `ColorCam_perms_module.zip` to `/sdcard/Download/`, then either:
- KernelSU app > **Module** tab > Install (+) > pick the zip, or
- Termux: `su -c ksud module install /sdcard/Download/ColorCam_perms_module.zip`

**Install the APK first**, then the module, then **reboot**.

## Step 4 – Check it worked
Open **Color Cam**. A toast says how many back lenses it found, e.g.
`Back lenses found: 2 (ultrawide ✓)`.
- 2+ lenses and the 0.5 chip shows up: the unlock worked.
- Only 1 lens: DerpFest isn't exposing the ultrawide. See Troubleshooting.

Permissions (camera, mic, location) are granted by the module on each boot.
If the app asks anyway, just tap Allow.

---

## Using the app
- **Modes:** VIDEO / PHOTO / NIGHT / PRO (tap the label)
- **Top bar:** flash (torch in video), timer 3s/10s, 4:3 or 16:9, grid, video resolution+fps (FHD/4K, 30/60), HDR/NIGHT (only appears if the ROM supports it)
- **Lens chips:** 0.5 / 1 / 2 (the 2 is digital zoom, the OnePlus 8 has no telephoto). Pinch to zoom, tap to focus.
- **NIGHT:** one long exposure (1, 2, 4 or 6 s, tap the "Night" chip to change). Use a tripod or rest the phone on something: any movement blurs it. The exposure is capped automatically in bright scenes so it won't blow out.
- **Look chip (top bar):** Std (untouched), Natural, Vivid, B&W. Natural is a calmer, slightly softer-contrast grade. It is *not* Hasselblad tuning (the OnePlus 8 never had it, that started with the OnePlus 9). Non-Std looks re-save the photo, which takes a second or two.
- **PRO:** EV, ISO, shutter, manual focus, white balance. AUTO resets the selected control.
- **Extras:** volume keys take a photo or start/stop video, last-shot thumbnail opens the gallery, GPS tagging, selfie mirroring.
- **Saves to:** `Pictures/ColorCam` and `Movies/ColorCam`

## What it can't do
No Oppo/OnePlus multi-frame Night (this app's Night is a single long exposure instead), HDR+ tuning, Hasselblad color, portrait blur, slow-mo, RAW/DNG, Dolby/10-bit video or full 48MP output. Those depend on proprietary camera code. Image quality will be close to a normal third-party camera app, not the stock one.

---

## Troubleshooting
- **Only 1 lens found:** run `su -c "getprop | grep camera.aux"`. It should print `com.nova.colorcam`. If not, reboot once more. If it's set but still one lens, the ROM's camera HAL ignores the whitelist and can't be fixed from the app.
- **No permissions granted:** `su -c "pm grant com.nova.colorcam android.permission.CAMERA"` (same for RECORD_AUDIO and ACCESS_FINE_LOCATION).
- **4K60 / 60fps fails or falls back:** the camera doesn't support it for that lens. Use 4K 30 or FHD 60.
- **Camera error / black preview:** `su -c "logcat -d | grep -i colorcam"` and send the output to Claude.
- **Uninstall:** remove the module in the KernelSU app, reboot, uninstall the app.
