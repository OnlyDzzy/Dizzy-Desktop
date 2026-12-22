# Dizzy Desktop

Dizzy Desktop — Android-приложение с собственным рабочим столом. Первый прототип открывает панель задач и окно диагностики устройства. Окно можно закрыть, снова открыть с панели задач и обновить показания вручную.

Рабочий стол рассчитан на альбомную ориентацию. На телефонах приложение запрашивает обе горизонтальные позиции. Отдельный портретный интерфейс запланирован на следующий этап.

## Сборка

Подготовьте JDK 17, Android SDK Platform 36 и Android SDK Build Tools 35.0.0. В Android Studio откройте корень проекта, выберите Gradle JDK 17 и дождитесь синхронизации.

Для сборки из терминала укажите пути к JDK и SDK в `JAVA_HOME` и `ANDROID_HOME`. Стандартный путь к SDK на macOS — `$HOME/Library/Android/sdk`.

Для Wayland установите Rust 1.95 с целями `aarch64-linux-android` и `aarch64-unknown-linux-musl`, а также Android NDK r28c. Укажите полный путь к `aarch64-linux-android30-clang` из NDK в `DIZZY_ANDROID_LINKER`. Gradle запускает Cargo с зафиксированным `Cargo.lock` и включает Android-композитор и Linux-клиент в один APK. Если Cargo не в `PATH`, задайте `DIZZY_CARGO`.

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

Для первой сборки нужен доступ к репозиториям Gradle и Maven. APK появится в `app/build/outputs/apk/debug/app-debug.apk`. Чтобы установить его на подключённое устройство или запущенный эмулятор, выполните `./gradlew :app:installDebug`.

Для прототипа выбраны Android 11 и выше, `compileSdk 36` и `targetSdk 36`. Поле Vulkan показывает версию, которую сообщает Android. Фактический запуск Vulkan и видеовывод проверяются отдельно.

## Обновление из приложения

На панели задач нажмите «Проверить обновления». Dizzy Desktop проверяет последний стабильный релиз публичного репозитория [OnlyDzzy/Dizzy-Desktop](https://github.com/OnlyDzzy/Dizzy-Desktop/releases). При наличии новой версии выберите «Скачать», затем «Установить». В первый раз Android может запросить разрешение на установку приложений из Dizzy Desktop. После выдачи разрешения вернитесь к диалогу, снова нажмите «Установить» и подтвердите обновление в системном установщике.

Для выпуска новой версии:

1. Увеличьте `versionCode` в `app/build.gradle.kts` и задайте `versionName`.
2. Соберите один подписанный APK с тем же идентификатором приложения и тем же ключом, что у распространяемой сборки. Храните ключ отдельно от репозитория.
3. Опубликуйте стабильный GitHub Release и приложите APK с именем `dizzy-desktop-<versionCode>.apk`. Например, файл для кода версии 3 должен называться `dizzy-desktop-3.apk`.

Обновлятор сверяет размер и SHA-256 из метаданных GitHub, затем проверяет идентификатор пакета, код версии и сертификат подписи APK. Тестовые debug-сборки обновляются только APK, подписанным тем же debug-ключом. Для публичной линейки установок нужен постоянный release-ключ с первого выпуска.

APK хранится в кэше Dizzy Desktop. При штатном сбое или отмене частичная загрузка удаляется. После принудительной остановки процесса остатки частичных загрузок очищаются при следующем запуске. Приложение хранит один готовый APK обновления и удаляет его при запуске установленной версии.

## Документация

- [Техническое задание](Dizzy_Desktop_Context_and_Technical_Spec.md)
- [Архитектура](docs/architecture/overview.md)
- [Дорожная карта](docs/architecture/roadmap.md)
- [Матрица устройств](docs/testing/device-matrix.md)
- [ADR 0001 — Android-основа](docs/decisions/0001-android-foundation.md)
- [Прототип Debian ARM64](linux/poc/README.md)

### Браузер Debian

После установки Debian нажмите «Браузер Links». Выберите ссылку касанием, проведите пальцем для перемещения указателя. «URL» открывает адресную строку, «Клавиши» вызывает клавиатуру. Ввод поддерживает печатные символы ASCII, физические стрелки, Enter, Escape, Tab и Backspace.

На первой сборке Gradle вызывает `native/wayland/browser.sh`. Нужны сеть, bash, curl, ar, tar с xz и shasum. Скрипт получает Links 2.29 и библиотеки Debian 13 ARM64, сверяет SHA-256 и включает их с уведомлениями об авторских правах в APK. Исходные пакеты доступны в каталогах Debian [links2](https://deb.debian.org/debian/pool/main/l/links2/), [brotli](https://deb.debian.org/debian/pool/main/b/brotli/), [gpm](https://deb.debian.org/debian/pool/main/g/gpm/) и [lzlib](https://deb.debian.org/debian/pool/main/l/lzlib/).

На эмуляторе с установленным Debian и debug APK запустите `bash native/wayland/smoke.sh emulator-5560 путь_к_каталогу`. Проверьте текст Dizzy123 на снимке browser-form.png. Тест использует локальные страницы. Для отдельной проверки HTTPS откройте ссылку Example.org.

### Графический Firefox ESR

После установки Debian выберите «Firefox ESR». Приложение распакует браузер и библиотеки из APK при первом запуске. Они занимают ещё около 349 МиБ и удаляются вместе с Debian. Профиль временный. При выходе через «Назад» история, закладки и данные сайтов удаляются. Не используйте эту сборку для личных аккаунтов.

Кнопка «Клавиши» вызывает Android IME. EN/RU переключает обработку латинских клавиш между QWERTY и ЙЦУКЕН. Кириллица из Android IME принимается напрямую. Кнопка URL передаёт Ctrl+L. Доступны одно графическое окно, касания, указатель и вертикальная прокрутка. Всплывающие окна и буфер обмена пока не поддерживаются.

Сборка требует Python 3.9+, curl, ar и tar с xz. Задача packageFirefox проверяет SHA-256 пакетов Debian из native/firefox/packages.lock. Для пересборки отдельного PRoot для Firefox используйте bash native/firefox/build-proot.sh с DIZZY_ANDROID_LINKER. Скрипт получает исходники Termux PRoot, применяет proot.patch и использует статическую libtalloc. Браузер работает с программным выводом через Wayland.

Проверка Firefox на ARM64-эмуляторе с установленным Debian и открытым окном Linux runtime выполняется командой `bash native/firefox/smoke.sh emulator-5560 .tooling/wayland-test`. Скрипт проверяет запуск и завершение, сохраняет снимок ввода для визуальной проверки. Для сетевой проверки нажмите Example.org на стартовой странице.
