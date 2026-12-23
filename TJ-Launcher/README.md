# TJ Launcher 1.0.0

Пакет `com.tjlauncher.app`. Проект содержит собственный Gradle Wrapper. Нужны JDK 17 и Android SDK 35.
Сборка и тесты выполняются в GitHub Actions через общий build-release.yml.
Для подписи Gradle читает абсолютный путь из `TJ_LAUNCHER_KEYSTORE` и пароль PKCS12 из `TJ_LAUNCHER_PASSWORD`.
Алиас `tj-launcher`. Данные подписи хранятся отдельно от репозитория.
