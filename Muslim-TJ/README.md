# Muslim TJ 1.0.0

Пакет `com.muslimtj.app`. Проект содержит собственный Gradle Wrapper. Нужны JDK 17 и Android SDK 35.
Сборка и тесты выполняются в GitHub Actions через общий build-release.yml.
Для подписи Gradle читает абсолютный путь из `MUSLIM_TJ_KEYSTORE` и пароль PKCS12 из `MUSLIM_TJ_PASSWORD`.
Алиас `muslim-tj`. Данные подписи хранятся отдельно от репозитория.
