# Changelog

All notable changes to Dogear, newest first. Each version is a Git tag. The format is based on
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## [Unreleased]

## [v1.2] - 2026-12-29

### Changed

- Every user enters their own Spotify client ID during setup; none is built into the APK any more. After
  updating, enter it once and log in again. Your library and positions are kept.
- Updated Gradle, Kotlin, Jetpack Compose and Gson.

## [v1.1] - 2026-12-28

### Added

- Mark a chapter as finished, or as not finished, from its menu on the book page.
- Finished books move to their own section at the end of the library, which starts collapsed.

### Changed

- All chapters before the current one count as finished. Their saved positions are kept.
- Android Auto lists only books that are not finished.
- Dogear sends far fewer requests to Spotify: titles and chapter lists are cached for a week, and
  interrupted loading continues where it stopped.
- When Spotify limits requests, Dogear waits as long as Spotify asks and shows the remaining time.
- The about page shows the exact version, taken from the Git tag.
- Updated the AndroidX libraries.

### Fixed

- The Spotify login could be lost when renewing it was interrupted.

## [v1.0] - 2026-12-25

First release.

### Added

- Search for audiobooks published as albums on Spotify.
- Library with several audiobooks, each with its own position and the progress of the whole book.
- Progress for each chapter; started chapters continue where you left off.
- Player with seeking within the chapter, and buttons to skip 15 seconds or a whole chapter in the
  notification.
- Android Auto: choose a book from the library with its cover, resume it and skip while driving.
- About page with version, privacy and license information.

[Unreleased]: https://github.com/PhilippSchick/Dogear/compare/v1.2...HEAD
[v1.2]: https://github.com/PhilippSchick/Dogear/compare/v1.1...v1.2
[v1.1]: https://github.com/PhilippSchick/Dogear/compare/v1.0...v1.1
[v1.0]: https://github.com/PhilippSchick/Dogear/releases/tag/v1.0
