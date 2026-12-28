# Прямой канал beta.8 · 28.12.2026
Действующая схема тестовой доставки описана в [UPDATES.md](UPDATES.md). Для прямой беты используется системный JobScheduler с ограничением сети. Публичный выпуск и сборки магазинов остаются проектом. Ниже сохранена исходная спецификация.

> Действует решение владельца от 27.12.2026 в DECISIONS.md. Все функции бесплатны, прежняя модель Plus и условия оплаты ниже имеют историческое значение. Приватность LOCAL_ONLY сохраняется. Межустройственный обмен отдельно не разрешён. Статус разработки см. в конце HANDOFF.md.

# Распространение, обновления, независимость — проект v0.3
Дата проверки публичных правил: 17.12.2026. Перед публикацией перепроверить актуальные требования.

## Каналы
Одна бизнес-логика и формат данных; Gradle product flavors `direct`, `rustore`, `play` + debug. Предпочтительно единый applicationId и один app signing certificate для перехода без удаления данных, если каналы/подписи совместимы и Android разрешает смену владельца обновления; отдельный .debug ID. Имя пакета окончательно выбрать до первого публичного релиза (бренд не утверждён). Для Google Play App Signing заранее решить импорт собственного app signing key, не путать с upload key; если один signing key не получится обеспечить, переход только через бесплатный шифрованный экспорт/импорт и отдельный ID, не обещать бесшовность. RuStore APK/AAB — согласовать сертификат до публикации. Один глобальный монотонный versionCode, versionName semver, одинаковая schemaVersion для каналов при одной версии. Никогда не распространять debug ключ или приватный release key.

- Direct: подписанный APK, HTTPS release endpoint (статический hosting/CDN, не персональный backend). Проверка в настройках вручную и по opt-in периодически WorkManager; не требовать аккаунт, не блокировать запуск при недоступности. Скачивание по согласию; проверка и системный PackageInstaller, который может требовать разрешение установки из этого источника и подтверждение пользователя. Не обещать silent install; если запрещено — официальный браузерный путь и понятная инструкция. Не обходить Android protections.
- RuStore: обновления через магазин/официальный SDK при необходимости, отдельный flavor; direct updater отсутствует по умолчанию. Не встраивать Play SDK. Проверить требования к биллингу и подписи перед публикацией.
- Google Play: AAB, Play update mechanism, при желании Play In-App Updates только в play flavor. Не скачивать APK/исполняемый код, REQUEST_INSTALL_PACKAGES отсутствует в manifest play, CI проверяет merged manifest и зависимости. Условия магазина имеют приоритет.

## Безопасный update protocol (не реализован)
`UpdatePort.check(channel,currentVersion,deviceCapabilities)` → Available/UpToDate/Unavailable/Error; direct запрашивает ограниченный подписанный манифест (без пользовательских данных): channel, packageName, versionCode, versionName, minSdk, supported ABI, artifact URL, bytes, sha256, cert SHA-256, publishedAt, expiresAt, keyId, release notes, signature. Канонизация подписываемых байт (RFC 8785 или фиксированный формат, выбрать при реализации). Ed25519/ECDSA поддерживаемой библиотекой; встроенный доверенный публичный ключ или TUF-like root metadata; отдельный offline root и release metadata signing key, план ротации/отзыва. TLS сам по себе недостаточен. Валидировать подпись до доверия URL/полям, origin allowlist HTTPS, запрет неизвестного redirect, freshness/replay и монотонность, packageName, channel, versionCode, размер и digest скачанного файла, certificate/signing lineage через APK parser/apksig; OS проверяет подпись повторно. Никакой загрузки DEX/SO/скриптов с исполняемым кодом. Подписывать артефакт и metadata отдельно; хранить ключи в защищённом offline/HSM хранилище, резерв и контролируемый доступ. При повреждении/отмене удалить временный APK, оставить текущую версию. Ошибка сети — backoff, не бесконечный запрос. Автоскачивание опционально по Wi-Fi и согласию, установка только системным путём. Для критического бага показать предупреждение; локальные данные и экспорт не блокировать.

Релизы: CI build/test/lint/verify dependencies, reproducible configs, SBOM, migration fixtures, проверка сертификатов, ручное утверждение подписания, staging/канареечный rollout по каналам. Не переключать людей на beta без согласия. Не откатывать старый APK с меньшим versionCode и несовместимой БД; при инциденте остановить rollout и выпустить исправление с большим versionCode, проверенной миграцией, read-only recovery/экспорт при проблеме. Upgrade тест N-1 и ранних поддерживаемых схем, отказ сети, bad signature, wrong package, downgrade, отмена установки, совместимость cross-channel при возможности. Разделить app schema migrations и server API versioning.

## Подписка / независимость
EntitlementPort с адаптерами DirectBilling/RuStoreBilling/PlayBilling (реальные провайдеры не выбраны); no-op Free в MVP. Не доверять клиентскому флагу Plus для серверных функций. В будущем валидация подписки на сервере и локальный ограниченный кеш entitlement, offline grace с понятными условиями; база никогда не закрывается. Для direct выбрать легальный платежный провайдер и чеки/налоги отдельно. Не обходить правила биллинга конкретного магазина. Облако/ИИ могут зависеть от сети; базовые действия нет. Прямая доставка не означает независимость от Android OS, требований идентификации и устройства.

## Проверенные источники
- Android developer verification: https://developer.android.com/developer-verification — глобальное расширение в 2027, прямое распространение возможно при соблюдении требований.
- https://developer.android.com/blog/posts/android-developer-verification-2027?hl=en — обновление от 19.11.2026.
- https://developer.android.com/studio/publish/app-signing — подпись и обновления.
- https://support.google.com/googleplay/android-developer/answer/16559646 — Play запрет самообновления вне Play.
- https://support.google.com/googleplay/android-developer/answer/12085295 — REQUEST_INSTALL_PACKAGES.
- https://www.rustore.ru/help/developers/publishing-and-verifying-apps/app-publication/apk-signature — подписи RuStore/Play.
- https://www.rustore.ru/help/developers/publishing-and-verifying-apps/app-publication/new-version-app — новые версии.
- https://developer.android.com/develop/background-work/services/alarms — точные/неточные сигналы и доступы.
- https://developer.android.com/topic/architecture/recommendations — Android архитектура/Compose.

## v0.5 — дополнение
Независимая offline-поставка архива, просмотра и индекса обязательна; модели локального OCR — bundled или добровольные отдельно подписанные пакеты данных (не исполняемый код), без обязательного Play Services. Локальные документы/фото не участвуют в update metadata, telemetry или облаке. Family Plus и оплата только после MVP, отдельный authorization/release gate. Перепроверить текущие требования всех каналов перед реализацией/релизом; существующие ссылки из v0.3 не являются гарантией неизменности правил.
