# Проект и решения

Dizzy Desktop — горизонтальный Linux-десктоп на телефоне внутри одного Android APK без root. Главный тестовый телефон пользователя — Xiaomi 15, Android 17. Управление графическое, терминал нужен лишь в крайних случаях. Приоритеты — скорость, аккуратное хранение данных, привычные окна и аниме-оформление с маскотом Dizzy.

## Карта проекта

- [Оболочка](../app/src/main/java/dev/onlydzzy/dizzydesktop/ui/) — рабочий стол, док, окна, мониторинг, каталог, файловый менеджер, резервные копии. В режиме внешнего экрана телефон служит тачпадом и клавиатурой.
- [Среда Linux](../app/src/main/java/dev/onlydzzy/dizzydesktop/runtime/) — Debian ARM64 через PRoot, профиль /home/dizzy, графические приложения. [Нативный Wayland](../native/wayland/) и XWayland отвечают за вывод и ввод.
- [Steam](steam.md) — Linux-клиент через FEX. Wine используется для Windows-установщиков, каталог игр доступен как диск G. Proton экспериментальный.
- [Обновления](../app/src/main/java/dev/onlydzzy/dizzydesktop/update/GitHubUpdates.kt) — публичный GitHub Releases. Для обновления через кнопку нужен APK с прежней подписью и возрастающим versionCode в [Gradle](../app/build.gradle.kts). Имя файла dizzy-desktop-<код>.apk. Проверить latest, доступность без входа и SHA-256 после публикации.

Работаем через Git по SSH и GitHub CLI. Ветки сверять перед отправкой. Не хранить в вики ключи, пароли, данные входа и содержимое профиля. Подробности сборки — в [README](../README.md).

## Диагностика экрана и CPU · 29 декабря

- Firefox ESR запускается как Debian ARM64 через PRoot с GDK_BACKEND=wayland и MOZ_ENABLE_WAYLAND=1. Steam Linux запускает клиент Valve и steamwebhelper через FEX, XWayland и PRoot. Рамки окон, управление, композиция и передача на Android реализованы Dizzy. GLES при показе кадра не означает, что Chromium внутри Steam использует GPU.
- В [desktop.rs](../native/wayland/src/desktop.rs) wl_output теперь сообщает текущий размер виртуального экрана сессии, в том числе при изменении окна. Ранее там всегда передавалось 1024×576, хотя xdg_toplevel уже получал размер окна. В [ClientResize.kt](../app/src/main/java/dev/onlydzzy/dizzydesktop/runtime/ClientResize.kt) габариты подгоняются пропорционально к пределу SHM 4096. Для Steam изменения размера объединяются за 160 мс, фокус передаётся сразу.
- [DizzyWorkspace.kt](../app/src/main/java/dev/onlydzzy/dizzydesktop/ui/DizzyWorkspace.kt) удерживает экраны во время работы внешнего рабочего стола. При отключении действует прежняя настройка. В [NeonDesktop.kt](../app/src/main/java/dev/onlydzzy/dizzydesktop/ui/NeonDesktop.kt) оба режима считают CPU по доступным процессам UID с учётом всех ядер. Это не общесистемная загрузка телефона. PSS читается только на вкладке приложения.
- AVD DizzySteam, виртуальный экран 3440×1440 / 240 dpi. dumpsys window показал KEEP_SCREEN_ON у MainActivity и Presentation, после отключения оба mHoldScreenWindow стали null. Наблюдались два процесса Firefox ESR с профилями разных рабочих столов, перерисовка страницы при растягивании окна и разворачивании. Реальный сигнал монитора и чёткость на Xiaomi не проверялись.
