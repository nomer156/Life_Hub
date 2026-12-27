> Действует решение владельца от 27.12.2026 в DECISIONS.md. Все функции бесплатны, прежняя модель Plus и условия оплаты ниже имеют историческое значение. Приватность LOCAL_ONLY сохраняется. Межустройственный обмен отдельно не разрешён. Статус разработки см. в конце HANDOFF.md.

# Архитектура native v0.3 — проект, не реализовано
## ADR-001: платформа
Android-first, Kotlin + Jetpack Compose, Material 3, Android Studio, Gradle Kotlin DSL, Gradle Wrapper, JDK согласно AGP; version catalog libs.versions.toml, Kotlin coroutines/Flow, ViewModel/UDF, Room + SQLite, DataStore, Hilt или ручной DI (решить после спайка), WorkManager. SQLCipher — кандидат для шифрования всей БД, проверить совместимость с Room и лицензию, производительность/миграции. Android Keystore для обёртывания ключей. Предложенный minSdk 26; targetSdk и стабильные версии SDK/AGP/Kotlin выбрать и закрепить при старте по актуальным требованиям каналов, не выдумывать будущие версии. Flutter рассмотрен, не выбран: платформенные API — ядро проекта. iOS не в MVP, domain без Android для возможного KMP. HTML не production.

## ADR-002: модульный монолит
Никаких микросервисов на устройстве. Структура (предложенная, не создана):
```
app/                         composition root, navigation, release flavors
core/model/                  UUID, Money, LocalDate/time, enums, IDs
core/domain/                 use cases, rules, projections, policies (pure Kotlin)
core/database/               Room entities/DAO, migrations, transactional repository
core/designsystem/           themes, tokens, components, accessibility
core/platform/               clock, CalendarPort, AlarmPort, permissions, files
core/security/               key provider, cryptography, export, policy checks
feature/home/                summary, tile layout, actions
feature/capture/             typed forms, draft, validation, preview
feature/tiles/               catalog, objects, settings, per-tile views
feature/history/             query, filter, record detail/edit
feature/calendar/            internal calendar and reminders
feature/settings/            privacy, export, updates, permissions
integration/direct-update/   only direct flavor, manifest and APK verification
integration/store/           per-store adapter (no dependencies in core)
integration/recognition/     future voice/OCR/AI adapters
integration/sync/            future Plus, no network by default
```
Dependency direction UI → domain ports/use cases ← data/platform adapters. app injects adapters. Domain cannot import Android, Room, Compose, billing SDK, network, JSON parser implementation. UI never writes DAO; immutable UI state + intent; screens observe Flow from database. Start with a manageable set of Gradle modules (app, core:model/domain/data/designsystem, platform, feature modules grouped), split on actual need, do not create 20 empty modules. Feature flags compiled in for MVP; no downloaded executable rules, no eval, no remote kill-switch for core.

## ADR-003: common data model
All durable IDs UUID, timestamps Instant UTC + zone ID for user-visible timed events; all-day date as LocalDate; recurring wall-clock vs instant explicitly distinguished. Creation and occurrence times distinct. Money signed or direction plus Long minor units, ISO currency, no Float/Double, no cross-currency totals without explicit rates. Unit metadata for mileage/weight/volume. Store typed schemas rather than indiscriminate text or EAV for everything.
| Entity | Core fields / indexes |
|---|---|
| Tile | id, templateKey, name, size, order, hidden, policyScope, archivedAt |
| Asset | id, tileId, kind, name, attributes schema/version, archivedAt |
| Event | id, kind enum, tileId?, assetId?, title, occurrence, createdAt, updatedAt, revision, subtype, payloadVersion, typed payload, rawText?; index tile+time, asset+subtype+time |
| TaskState | eventId unique, status, due?, completedAt?, revision |
| Transaction | id, sourceEventId, effectKey unique per event, amountMinor, currency, direction, categoryId?, originScopes |
| Rule | id, version, trigger schema, assetId?, interval, enabled, actions, ownerScope |
| Reminder | id, ruleId?, sourceEventId, activeKey, dueDate/Instant/threshold, zone, status, generation, occurrenceId; unique active rule+asset+kind (partial index or transactional invariant) |
| Attachment | id, sourceEventId, encrypted blob ref, mime, size, checksum, originScopes |
| ExternalAction / Outbox | id, idempotencyKey, eventId, revision, channel, targetId?, state, attempts, lastErrorCode; unique key |
| PrivacyPolicy | scopeId, cloudAllowed, attachmentsAllowed, aiAllowed separate, version |
| Projection | optional materialized view/read model, derived only, rebuildable |

Relationships: a tile is presentation not security boundary alone; event provenance independent of UI; records can exist without tile; removal archives scope metadata, does not loosen privacy. Finance sees transaction once, not copied note; multiple finance tiles may show same transaction filtered, global total deduplicated. Deleting source event removes/reverses derivative after confirm, cancels reminders and schedules external cleanup; destructive migration fallback prohibited. Enforce FKs, typed payload versions, unique IDs, soft delete/tombstone for future sync. Search FTS with local index within encryption boundary; Russian stemming candidate; do not index protected attachments outside DB.

## ADR-004: deterministic rule engine
Command → validate and normalize draft → preview plan → confirm revision → DB transaction (event + effects + reminder + outbox) → observe projections → platform runner outside transaction. Derived effect IDs deterministic from eventId + ruleId + semantic actionKey, ruleVersion captured, revision for stale processing. Re-run idempotent. Explicitly typed whitelist: AddTransaction, ScheduleReminder, ScheduleThreshold, ExportCalendar, UpdateAssetMetric; conditions type/category/asset/date/interval; no arbitrary user JS. User-defined recipes later via data DSL with validation, limits, cycles prohibited, local versioning. Preview never changes data. Missing/ambiguous inputs ask once or save unclassified. Notes can be stored unparsed. Plan cancellation before commit no side effects. External retries only when safe; calendar query/reconcile with persisted linkage; timeout ambiguous → mark needs review, do not blindly duplicate. Permission denial never rolls back local fact. Edits regenerate effects transactionally; existing external links update only if owned and permitted; never delete unrelated calendar records. If repeated maintenance, choose latest confirmed occurrence per rule/asset, recompute on correction/deletion. For interval calendar months use calendar arithmetic, explicit end-of-month policy, not fixed 30 days. Mileage rule threshold independent of schedule; show stale reading. Timezone changes, DST gap/fold, reboot and clock change re-evaluate intended wall-clock recurrence. No auto medical/veterinary interval without user-confirmed advice.

## ADR-005: platform integrations
`ClockPort`, `LocalRepository`, `CalendarPort`, `AlarmPort`, `FilePort`, `RecognitionPort`, `UpdatePort`, `EntitlementPort`, `SyncPort`. MVP local-only adapters, `NoOp` future adapters return unavailable, never success. Calendar internal first; user-confirmed ACTION_INSERT can avoid write permission; direct write/read optional scoped and separate consent with provider/calendar selection and external link. Calendar account may upload; warn clearly. AlarmManager exact only when allowed; Android 13+ notification permission, Android 12+ exact alarm access, check canScheduleExactAlarms; fallback approximate clearly labelled, use OS clock intent when appropriate. No promise of ringing when revoked, force-stopped, Doze/OEM restrictions; WorkManager for deferred work not exact alarms. Reconcile boot/update/time changes; no battery exemption dark patterns. Alarm/timed notification vs calendar reminder separate; prevent duplicate alerts unless chosen. Test on Xiaomi/stock Android with permission denied/granted and battery modes. Voice native offline recognition verify locale/device; don't silently use cloud recognizer. Photo picker scoped access; OCR locally if tested, strip EXIF before external export, object model/catalog later, no inference of purchase or price. Background operations don't request mic/camera.

## ADR-006: lifecycle, testing and CI
Source in Git; protected main, branches, PR, signed release artifact, CI lint/test/build, dependency locking/verification and SBOM; secrets not repo/CI logs. Tests: pure rule plans, property/invariant tests for duplicates and money, DAO transaction and migration fixture for every schema, platform contract fakes, Compose semantics UI, real device permissions/alarms/backup/same-key upgrade. No live personal data fixtures. Crash recovery and outbox after process death. Performance target proposal: first screen under 2s on midrange device, local simple write under 300ms excluding OS action; benchmark before claims. No production analytics unless explicit consent. Native stage 1 acceptance: encrypted DB, migration from sample version, one event produces one transaction + one active reminder, edit/cancel idempotent, system failure visible, no network required. See SECURITY/DISTRIBUTION.

## ADR-007 (v0.4): каталог специализированных инструментов
Решения v0.4 имеют приоритет над прежним UX. `PresetRegistry` в pure Kotlin: versioned definitions, `FieldSchema` sealed types, validation per kind, `PresetPreference` per tile, `CaptureContext(tileId?, assetId?, presetKey?, source)`; `ContextResolver` выбирает 0/1/N без скрытых эвристик, исключает архив. `Draft` хранится отдельно от фактов, не запускает правила, в native шифруется и имеет стабильный id. `PresetFormRenderer` строит UI из schema + специализированных composables для показаний/документов. Домен решает эффекты, UI не вычисляет деньги/сроки. `ProjectionProvider` typed by preset family: car, home, finance, health, pets, docs, task, shopping; агрегирует исключительно совместимые объекты/единицы. Не создавать 42 независимых БД/feature modules. Подробности и будущие механики в PRESETS.md. Для custom — whitelist типизированных полей, запрет eval и загрузки кода; менять display/defaults без потери версии старых событий. Архив сохраняет provenance; сроки управляются явно. Undo native = компенсирующая команда с revision check, не откат всей БД. Избранное/последние инструменты — локальная проекция, а не аналитика на сервере. Нативный системный виджет использует безопасный deep link в CaptureContext; чувствительные данные скрыты по умолчанию. Все API-проверки/дистрибуция/безопасность v0.3 остаются актуальными проектными предложениями; конкретные версии зависимостей проверить перед спайком.

## ADR-008 (v0.5): области и объекты
Единая предметная область с templateKey; пользовательская Tile — представление (scope+filters+settings), а не владелец данных. Asset получает stable ID, domainKey, kind, parentAssetId?, spaceId, ownerScope, lifecycle, schemaVersion. Связь к области, а не к единственной UI-карточке; удаление/скрытие вида не удаляет объекты. Дом объединяет недвижимость, Транспорт — совместимые виды. Catalog registry: capabilities(kind), enabled tools, conditional field visibility, typed projections, 0/1/N. Исторические tileId в модели v0.3 — UI context; при новой схеме предусмотреть стабильный scope/domain. Не делать миграцию HTML в native.

## ADR-009: документный архив / локальный поиск
Дополнить conceptual model сущностями DocumentSeries, DocumentVersion, Blob, VersionBlob, DocumentLink, AttachmentLink, ExtractedPage, IndexJob, DocumentReminderBinding (см. DOCUMENTS_AND_SEARCH). Порты LocalDocumentRepository, BlobStore, DocumentRenderer, TextExtractor, LocalOcr, SearchIndex, ImportPort. Domain принимает проверенные данные, не знает конкретный renderer/OCR. UI встроенного просмотрщика, OCR jobs persistent и ограничены, индекс внутри шифрованной DB. Атомарный staged import и reconciliation файлов/БД, generation guards, immutable versions, links many-to-many; не смешивать latest/effective. Реализация и библиотеки только после 1B.

## ADR-010: неизменяемая граница LOCAL_ONLY
PrivacyPolicy дополняется классом передачи LOCAL_ONLY / EXPLICIT_ELIGIBLE; документы/фото и производные всегда LOCAL_ONLY, независимо от Plus, tileId, spaceId. Privacy gate проверяет transitive provenance до создания любого внешнего payload, индекс/миниатюры/файлы защищены, запрещена передача в AI/family/OS index. Отдельный локальный ручной экспорт по SECURITY. Не разрешать старому attachmentsAllowed обойти D003. Дополнить model Space/Owner IDs (локальный personal space без аккаунта), revision/tombstone для будущей синхронизации, не внедрять backend.

## ADR-011: главная и быстрый ввод
QuickCaptureCommand, ShoppingList/ShoppingItem, TaskState/ReminderOccurrence, parser pure domain, editable preview, no mandatory tile/object; UI показывает статус фактического системного эффекта. Разрешение только после ROADMAP. Новые feature/documents/search/quickcapture возможны как пакеты в существующей структуре; выделение в Gradle modules по необходимости. Не создавать сейчас исходники.
