# ADR 0002. Debian ARM64 для первого Linux-окружения

Статус — Debian ARM64 и rootless runtime интегрированы. Wayland compositor остаётся следующим этапом.

Dizzy будет запускать Debian ARM64 в пользовательском пространстве поверх Android. Оболочка Dizzy на Kotlin/Compose остаётся Android-интерфейсом. Для первого испытания выбран минимальный официальный образ Debian 13 Slim с зафиксированным ARM64-манифестом и PRoot-Distro в Termux. Скрипт проверки хранит точный digest образа.

Debian Stable даёт официальную поддержку ARM64 и стабильную базу для воспроизводимой проверки. Выбор оконного интерфейса и возможного игрового стека остаётся независимым от дистрибутива.

Первый стенд использует отдельный экземпляр Termux на тестовом эмуляторе. Успех на этом стенде подтверждает выполнение Debian-команд из обычного Android UID в Termux. В Dizzy PRoot поставляется как native library APK вместе с Android-совместимым loader. Debian rootfs хранится во внутреннем каталоге приложения, а UI управляет установкой, удалением и проверкой запуска. Графический слой будет встроен в Android-процесс через native Wayland compositor и Android Surface.

Источники: [архитектуры Debian](https://www.debian.org/releases/stable/), [PRoot-Distro](https://github.com/termux/proot-distro), [ограничения Android на запуск файлов](https://developer.android.com/about/versions/10/behavior-changes-10#execute-permission).
