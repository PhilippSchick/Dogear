# Installing Dogear and using it with Android Auto

Dogear is not in the Play Store. You install it from an APK file, and Android Auto shows it only after
you change one setting. Menu names can differ slightly between phones.

## Before you start

You need:

- A phone with Android 13 or later
- The Spotify app, logged in with a Premium account
- A Spotify client ID. [Get a client ID](#get-a-client-id) explains how to create your own. You can also
  use the one of a friend or family member who has added you to their app.
- For the car: Android Auto, already set up and working with your car

Only install an APK from the [releases page](https://github.com/PhilippSchick/Dogear/releases/latest) or one
that you got directly from someone you trust.

## Install the app

1. Download the APK from the [releases page](https://github.com/PhilippSchick/Dogear/releases/latest) on
   your phone, or copy it there, and tap it, for example in the Files app.
2. Android asks whether this app may install unknown apps. Tap **Settings**, turn on **Allow from this
   source** and go back.
3. Tap **Install**. If Play Protect offers to scan the app, you can let it do so.
4. Turn **Allow from this source** off again if you like. Dogear keeps working.

**If the installation is blocked:**

- On Samsung phones, **Auto Blocker** may be the reason. It is in the settings under **Security and
  privacy**. Turn it off for the installation and on again afterwards.
- Google is introducing
  [developer verification](https://support.google.com/android/answer/17588095), at first in a few
  countries and from 2027 worldwide. If Android then refuses apps from unverified developers, turn on
  **Allow apps from unverified developers** under **Settings > System > Developer options**. This
  one-time step includes a waiting period of 24 hours.

## Get a client ID

Spotify allows only five people per client ID, so Dogear does not come with one. You do this once.

1. Open Dogear and tap **Get started**. It guides you through the following steps.
2. Copy the **redirect URI** with the button next to it: `onl.schick.dogear://callback`
3. Tap **Open the Spotify dashboard**, log in with your Premium account and tap **Create app**. Choose any
   name and description, paste the redirect URI, accept the terms and tap **Save**.
4. In your new app, open the **Basic Information** tab and tap **Edit** next to **App details**. Under
   **Android packages**, enter the **package name** and the **SHA-1 fingerprint** from Dogear, then tap
   **Save**.
5. In your app, open **User Management** and add yourself with your full name and the email address of
   your Spotify account. Do the same for everyone else who will use this client ID.
6. Copy the **client ID**. It is in the **Basic Information** tab under **Credentials**. Dogear does not
   need the client secret; never pass that on.

## Set up Dogear

1. Enter the client ID on the last page of the setup, tap **Log in with Spotify** and confirm.
2. If Spotify asks whether Dogear may control it, allow it.
3. Search for an audiobook, open it and tap **Add to library** or **Play**.
4. Check that playback works on the phone before you try it in the car.

## Turn it on in Android Auto

Do this once, while the car is parked or at home. The car does not have to be connected.

1. Open the Android Auto settings on the phone. Searching the phone's settings for "Android Auto" is
   the quickest way.
2. Scroll down to **Version** and tap it, so that **Version and permission info** appears.
3. Tap **Version and permission info** 10 times, until Android Auto asks **Allow development
   settings?** Tap **OK**.
4. Open the menu with the three dots at the top right and tap **Developer settings**.
5. Turn on **Unknown sources**. Leave everything else as it is.
6. Disconnect the phone from the car and connect it again.

This setting lets Android Auto show every media app that did not come from a store, not only Dogear.

## Use it in the car

1. Connect the phone and open **Dogear** from the list of apps on the car's screen.
2. Choose a book. It continues where you stopped.
3. Use the buttons to skip 15 seconds or a whole chapter.

Finished books are not listed. There is no search and no voice control in the car, so add new books on
the phone before you drive.

## If something does not work

| Problem | What to do |
| --- | --- |
| Dogear is missing in the car | Check **Unknown sources** again. Then look in the Android Auto settings under **Customize launcher** whether Dogear is turned on, and reconnect the phone. |
| The list of books is empty | Open Dogear on the phone, log in and add a book that is not finished. |
| "Could not connect to the Spotify app" | Open Spotify, check that you are logged in, then tap **Connect** in Dogear. |
| The browser shows an error instead of the login | The client ID or the redirect URI is wrong. Go back to Dogear and compare both with the dashboard. |
| Login works, but Dogear cannot connect to the Spotify app | Check the package name and SHA-1 fingerprint in the dashboard. |
| Login fails, or you see "HTTP 403" | Your Spotify account has probably not been added under user management, see [Get a client ID](#get-a-client-id). |
| "Spotify is limiting requests" | Wait as long as the message says. Do not log out, that does not help. |

## Updates

Install the new APK over the old one. Your library and positions are kept.

After updating from version 1.1 or older, Dogear asks for a client ID once. Enter it and log in again.

Do not uninstall Dogear or log out first: both delete your library and all saved positions. If Android
reports a conflict with the installed app, ask the person who gave you the APK. It was probably signed
with a different key.
