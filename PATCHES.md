# Patches on top of upstream innoextract

This fork tracks [dscharrer/innoextract](https://github.com/dscharrer/innoextract) (`upstream` remote)
and adds an Android app (`android/`). Every change to upstream code is a separate commit;
`git log upstream/master..master -- . ':!android' ':!.github'` lists them.

When syncing (`git fetch upstream && git rebase upstream/master`), drop patches that were merged
upstream and update this table.

| Patch | Upstream | Status | Files |
|-------|----------|--------|-------|
| Progress hook for embedding (Android progress bar / cancel) | — | ours only | `src/util/console.{hpp,cpp}` |
| Support Inno Setup formats through 7.1.0 (author: mplabsorg) | [PR #219](https://github.com/dscharrer/innoextract/pull/219) | pending upstream | `src/loader`, `src/setup`, `src/stream`, `src/util/storedenum*`, `VERSION`, `tests/fixtures` |

## Android build notes

- The app version is set only in `android/app/build.gradle.kts` (`versionName`); the innoextract
  version and supported Inno Setup range are generated from `VERSION` by upstream's
  `cmake/VersionString.cmake`, as in the desktop build.
- `android/app/src/main/cpp/CMakeLists.txt` globs `src/**/*.cpp`; new upstream sources are picked up
  automatically, test sources (`util/test.cpp`, `*_test.cpp`) and `cli/main.cpp` are excluded.
