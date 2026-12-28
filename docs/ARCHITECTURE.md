# Architecture

An overview for developers who are new to the code. The [README](../README.md) explains what Dogear does
and how to build it. Details are in the comments next to the code.

## The idea

Dogear produces no sound. The Spotify app plays, and Dogear tells it what to play, watches how far it got
and saves that position. Most of the design follows from this: Dogear never knows the state for sure, it
can only ask Spotify again and again.

Audiobooks are ordinary albums on Spotify and chapters are their tracks. In the code they are called
`Book` and `Chapter`.

## Overview

The app is one Gradle module with one package, plus one for the theme. There is no dependency injection,
database, ViewModel or navigation library.

```mermaid
flowchart TD
    UI["MainActivity, Screens<br>(Compose)"] --> State[AppState]
    Car["Android Auto,<br>notification"] --> Service[PlaybackService]
    Service --> State
    State --> Store["PositionStore<br>(permanent)"]
    State --> Cache["BookCache<br>(one week)"]
    State --> Api[SpotifyApi]
    State --> Remote[SpotifyRemote]
    Api --> Auth[SpotifyAuth]
    Api --> Web[Spotify Web API]
    Remote --> App[Spotify app]
```

| File                           | Responsibility                                                                 |
|--------------------------------|--------------------------------------------------------------------------------|
| `AppState.kt`                  | The center: holds all state and controls login, library, playback and tracking |
| `MainActivity.kt`              | Entry point, return from the login, switching between the screens              |
| `Screens.kt`                   | The Compose screens and the player at the bottom                               |
| `PlaybackService.kt`           | Media3 service for the notification and Android Auto                           |
| `SpotifyRemote.kt`             | Wraps the App Remote SDK, which controls the installed Spotify app             |
| `SpotifyApi.kt`                | Web API requests, rate limits, and the models `Book`, `Chapter` and `Album`    |
| `SpotifyAuth.kt`               | Login with PKCE, stores the client ID, stores and renews the tokens            |
| `Positions.kt`                 | `PositionStore` and the rules for positions and progress, as plain functions   |
| `BookCache.kt`                 | Titles and chapter lists on disk                                               |
| `Cover.kt`, `CoverProvider.kt` | Covers for the UI and for Android Auto                                         |

## State

There is one `AppState` per process, shared by the UI and the service through `AppState.get()`. It must be
used from the main thread only. The UI reads its Compose state and calls its functions; it keeps only
small things itself, such as whether the search is open.

Two books matter at a time, and they can differ:

- The **open** book (`openBook`, `openChapters`, ...) is the one shown on the book page.
- The **active** book (`activeBook`, `activePosition`, ...) is the one started last. Only its position is
  tracked.

`live` is what Spotify reported last. Its `chapter` is null when anything but the active book is playing,
for example music.

## Two ways to Spotify

| Way                              | Used for                                                       |
|----------------------------------|----------------------------------------------------------------|
| **App Remote** (`SpotifyRemote`) | Reading what is playing, pausing, seeking, turning shuffle off |
| **Web API** (`SpotifyApi`)       | Searching, loading books, starting playback                    |

Playback starts through the Web API because only that can start right at a position. If it fails, App
Remote starts the chapter from the beginning and Dogear then seeks.

## Starting a chapter

All ways to start playback end in `AppState.start()`:

1. Save the position of the book that was playing.
2. Turn `tracking` off and make the new book the active one.
3. Start the service, connect to the Spotify app if necessary and turn shuffle off.
4. Send the start command.
5. `awaitTarget()` checks until the right chapter plays at the right position, and seeks if necessary.
6. Turn `tracking` on.

If a step fails, tracking stays off and the saved position is unchanged. Keep it that way: otherwise a
failed start would overwrite the position with the beginning of a chapter.

## Tracking the position

While the app is visible or the service runs, `ensureLoop()` asks Spotify for its state every second.
`track()` saves the position every 5 seconds, and at once when the chapter changes or playback is paused
or resumed. The service keeps this going with the phone locked. It stops after 10 minutes without playback.

A book started in the Spotify app is therefore not tracked, unless it is the active book and Dogear is
still running.

Spotify sometimes plays another version of a track with a different ID. `findChapter()` then compares title
and length.

A chapter counts as finished 20 seconds before its end. All chapters before the current one count as
finished too, but this is only calculated for display and not saved.

## Stored data

| What                         | Where                                       | Lifetime           |
|------------------------------|---------------------------------------------|--------------------|
| Library, positions, progress | Preferences `positions`                     | Until logout       |
| Login tokens                 | Preferences `tokens`, excluded from backups | Until logout       |
| Client ID the user entered   | Preferences `tokens`, excluded from backups | Until replaced     |
| Titles and chapter lists     | Files in the cache directory                | One week           |
| Covers                       | Memory                                      | While the app runs |

The format of `positions` is described at `PositionStore`. Installed apps hold data in it, so new versions
must still be able to read it.

## Android Auto

`PlaybackService` offers the unfinished books as a list. `SpotifyPlayer`, in the same file, is a Media3
player without sound: it shows the state of `AppState` and passes commands on to it. Android Auto may start
the service without the app ever having been opened, so nothing may rely on `MainActivity`.

The service accepts only Android Auto, trusted system apps and Dogear itself. Android Auto cannot load list
covers from the web, so `CoverProvider` downloads them for it.

## Rules from Spotify

Some code looks unusual because of Spotify's terms and design guidelines. Do not change these without
checking them:

- Titles and chapter lists are stored for a week at most, covers not at all.
- There is no voice control, and therefore no search in the car.
- Covers are not cropped, tinted or covered.
- The Spotify logo and a link to Spotify are always shown with its content.

Dogear itself also never logs titles, names or other Spotify content.

## Errors and rate limits

`AppException` carries a translatable text. `AppState.attempt()` catches errors, shows them as `message`
and logs only a technical name. `LoginRequiredException` leads back to the login screen; library and
positions are kept.

When Spotify answers with HTTP 429, `SpotifyApi` sends no more requests to that group of endpoints until the
time Spotify asked for has passed, even after a restart. The groups are separate, so playback can still
work while the search has to wait.

## Tests

`./gradlew testDebugUnitTest` runs the unit tests for the rules in `Positions.kt`, for `BookCache` and for
checking the client ID. Put new logic into plain functions like those, so it can be tested without
Android. Login, playback and Android Auto have no automated tests and must be tried on a device with the
Spotify app.

## Where to start

- Playback and tracking: `start()`, `awaitTarget()` and `track()` in `AppState.kt`
- User interface: `MainScreen()` in `MainActivity.kt`, then `Screens.kt`
- Android Auto: `LibraryCallback` and `SpotifyPlayer` in `PlaybackService.kt`

Comments and texts are in English. Texts shown to the user belong in `strings.xml`.
