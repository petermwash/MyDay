# My Day identity and app lock

[Launcher artwork](my-day-512.png) · [Light lock screen](locked-light.png) · [Dark lock screen](locked-dark.png) · [Large text](setup-large.png)

## Unlocking the app

Open My Day and follow Android's verification prompt. A strong enrolled fingerprint or face can unlock the app. The phone's PIN, pattern or password is the fallback. If verification is cancelled or a sensor is locked out, tap **Unlock** to retry or **Use screen lock** to ask for the device credential. Anyone who can verify with the phone's accepted biometrics or screen lock can access My Day.

A device without a secure screen lock stays on the setup screen. Choose **Open security settings** to configure one, return to My Day and complete verification. My Day never asks you to type a PIN into its own UI.

Leaving the foreground locks the entire app, including the planner and habits. This also applies to opening a file picker and to Activity recreation. After returning, authenticate again. A draft held by its ViewModel can then be resumed. The passphrase fields for encrypted backups are cleared when the private UI is removed. If Android destroys the Activity during a file selection, start that file action again.

## Scope and implementation

- [AccessViewModel](../../app/src/main/java/com/nyoike/myday/access/AccessViewModel.kt) owns the foreground session. An unlock is never serialized. [MainActivity](../../app/src/main/java/com/nyoike/myday/MainActivity.kt) composes private screens only after success and disposes them on pause, including dialogs. [BusinessDocuments](../../app/src/main/java/com/nyoike/myday/business/BusinessDocuments.kt) keeps the picker result separate until verification.
- [AndroidAuthenticator](../../app/src/main/java/com/nyoike/myday/access/AndroidAuthenticator.kt) uses [AndroidX Biometric](https://developer.android.com/identity/sign-in/biometric-auth). Android 11 and newer support a combined Class 3 biometric and device credential prompt. Android 8–10 use separate system screen-lock confirmation when needed. Android owns biometric enrollment and verifies the user.
- The Activity requests [secure window protection](https://developer.android.com/security/fraud-prevention/activities) and disables recent-task screenshots explicitly from API 33. This limits screenshots and screen sharing. It cannot protect an already exported report or a compromised device.
- This change protects access through the app. The [private Room database](../persistence.md) and its schema are unchanged. Background monthly processing continues while the UI is locked. Keep the separate passphrases for encrypted business backups. Plain-text reports remain readable outside My Day.

## Artwork

The [adaptive foreground](../../app/src/main/res/drawable/ic_launcher_foreground.xml) combines clock hands, a check and a sun. The 108-unit layer keeps the mark within the [adaptive icon safe area](https://developer.android.com/develop/ui/views/launch/icon_design_adaptive). The same silhouette supplies the round launcher, Android's wallpaper-tinted monochrome layer, the [starting theme](../../app/src/main/res/values/themes.xml) and the [lock screen](../../app/src/main/java/com/nyoike/myday/access/UnlockScreen.kt). Each color is solid. The clock's existing animated palette remains in use inside Day.

The [rendering test](../../app/src/test/java/com/nyoike/myday/IdentityRenderingTest.kt) draws the native vector into the 512-pixel master and the five density pairs in `app/build/reports/identity`. It renders only public fixture screens. To regenerate previews, run `./gradlew :app:testDebugUnitTest --tests '*IdentityRenderingTest'`. Copy the rendered mipmap directories to `app/src/main/res` after checking the images.

The initial concept used the built-in image generator. The shipping vector is a geometric drawing with the project's blue, a warm white and a gold accent. The original concept prompt follows.

> Use case: logo-brand. Create a single ultra-clean vector-friendly app icon for My Day, an analog day planner with tasks and habits. Square 1:1 full bleed absolutely solid electric royal blue #1A47FF. One large perfectly centered graphic occupying about 72% of the image. A boldly drawn warm white clock ring with a small opening on its upper right where a single detached flat apricot-gold circular sun dot sits at about 1:30. Inside, two bold warm white rounded clock hands form an unmistakable asymmetric check mark pointing toward that dot. Center the pivot a little down and left of center. Carefully balanced geometric forms with rounded ends, distinctive and premium at tiny size. Absolutely no text, borders, rounded square container, gradients, shadows, glows, 3D effects, ticks or other objects. Just three flat solid colors, clean curves.
