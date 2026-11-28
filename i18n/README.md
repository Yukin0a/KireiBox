# Languages

Each language of the app is a folder of this module:

| Folder | Language |
|---|---|
| `src/main/res/values` | English: the default and the fallback |
| `src/main/res/values-zh-rCN` | Simplified Chinese |

Each folder names its language in `language_tag`. On the first launch the app picks the primary
system language if it has that language, and English otherwise. After that only the user changes it.

## Add a language

1. Copy `src/main/res/values` to `src/main/res/values-<qualifier>` (`values-de`, `values-pt-rBR`),
   set its `language_tag` to the language's tag (`de`, `pt-BR`) and translate the rest.
2. Add the language to `appLanguages` in `app/build.gradle`, for example `'de': 'de'` or
   `'pt-BR': 'pt-rBR'`. English stays first.
3. Run `./gradlew :i18n:lintDebug :app:testDebugUnitTest`. Lint fails on a text that a folder lacks;
   `AppLanguageTest` fails when the build list and the folders disagree.

## Details in the code

- On a first launch on Android 13 and later, `AppLanguage` enables AppCompat's
  `AppLocalesMetadataHolderService`. Otherwise AppCompat would move its stored language into the
  system once, in the background, and could write "no language" over the one the system holds.
  Below 13 the service stays disabled, so the move still happens after a system update.
- On Android 13 and later the first launch sets the language through `LocaleManager` directly,
  because AppCompat needs an activity that already exists. A desktop shortcut's request stays in the
  intent until its game is found and survives the relaunch that follows.
- The Language page checks the language whose folder the resources resolve to (`language_tag`).
  That is the translation on screen, even when the user picked the system default in the Android
  settings.
- `GameProcessLocales` restores the default locale in the engine processes; an engine activity's
  own configuration still carries the app language.
- `appLanguages` feeds `localeFilters`. With `resourceConfigurations`, lint would read only
  two-letter codes and stop checking `zh-rCN`. `generateLocaleConfig` needs
  `app/src/main/res/resources.properties` to name the language of the unqualified folder.
- The bundle's language split is off, since the user picks the language in the app. Lint's
  `AppBundleLocaleChanges` check can't read that setting, so `AppLanguage` suppresses it.
- Robolectric runs on SDK 35 (SDK 36 needs Java 21) and on SDK 32 for the AppCompat path. It reads
  the system languages from the system resources, so the tests set them there.
