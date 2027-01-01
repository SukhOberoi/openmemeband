# Google Home lights

The Lights band app switches, dims and colours the lights in your Google Home from the band: warm to cool whites, and any colour for RGB bulbs. Any light the Google Home app can control works, including bulbs linked from another app such as Wipro Next, Smart Life or Philips Hue.

The band has no network of its own, so the phone does the talking: the band app asks OpenMemeBand, and OpenMemeBand asks Google Home through Google's [Home APIs for Android](https://developers.home.google.com/apis/android/overview). Keep the phone connected to the band and online.

## Why you build it yourself

Google gives the Home APIs SDK only to signed-in developers, as a download, and it isn't on a public Maven repository. So it can't be in this repository or in CI builds. Builds without it still have the Lights screen, which says the build can't reach Google Home.

You also need your own (free) Google Cloud project, because Google only lets an app see a home after the home's owner agrees on Google's consent screen, and an app that isn't published can only ask its test users.

## Set it up

You need JDK 17, the Android SDK (see [CONTRIBUTING.md](../CONTRIBUTING.md#development-setup)) and Node 22.

1. **Get the SDK.** Sign in at [developers.home.google.com/apis/android/sdk](https://developers.home.google.com/apis/android/sdk), download the Home APIs Android SDK and unzip it into `homeapis-sdk/` at the repository root, so that `homeapis-sdk/com/google/android/gms/play-services-home/<version>/` exists. The folder is gitignored. The build picks the newest version it finds there.
2. **Create the OAuth client.** In the [Google Cloud console](https://console.cloud.google.com/):
   - Create a project.
   - Under **APIs & Services → OAuth consent screen**, choose **External**, fill in the app name and your email, and add your own Google account under **Test users**. Leave it in testing.
   - Under **APIs & Services → Credentials → Create credentials → OAuth client ID**, choose **Android**. The package name is `club.touchtech.openmemeband.debug` for a debug build (`club.touchtech.openmemeband` for a release build). The SHA-1 is your signing key's: `./gradlew :app:signingReport` prints it under `Variant: debug`.
3. **Build the band app and the APK.**

   ```
   (cd bandapp/lights && npm ci --ignore-scripts && npx aiot build)
   mkdir -p app/build/generated/bandapps/bandapps
   cp bandapp/lights/dist/*.rpk app/build/generated/bandapps/bandapps/omb-lights.rpk
   ./gradlew :app:assembleDebug
   ```

   Do the same for `bandapp/nav` (`omb-nav.rpk`) and `bandapp/qr` (`omb-qr.rpk`) if you want them offered too.
4. **Install and connect.** Install `app/build/outputs/apk/debug/app-debug.apk`. In OpenMemeBand, open **Band → Lights**, tap **Connect**, pick your Google account and the home with your lights, then tap **Install** to put Lights on the band.

On the band, open **Lights**. With one light it opens straight to the power button; with more, tap a row's switch to turn a light on or off, or the name for its screen. There, **Brightness** and **Colour** open a bar you tap or drag; the light changes when you lift your finger.

## If something's wrong

- **"Can't reach Google Home" or Connect does nothing**: the OAuth client's package name or SHA-1 doesn't match the APK you installed, or your account isn't a test user.
- **A light is missing**: Lights shows devices Google Home calls lights (on/off, dimmable, colour temperature and colour lights). A smart plug isn't one. Only the home you picked is shared; tap Connect again to pick another.
- **A light shows Offline**: Google Home can't reach it either. Check it in the Google Home app.
- To take access back, open the Google Home app → **Settings → Linked apps**, or your Google Account → **Third-party apps & services**.
