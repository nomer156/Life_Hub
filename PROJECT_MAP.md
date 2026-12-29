# Карта файлов v0.5
Все перечисленные файлы существуют; будущие native modules описаны только в ARCHITECTURE. При добавлении файла обновить карту.

| Путь | Назначение |
|---|---|
| START_HERE.md | Начало работы владельца/Astra, ограничения |
| README.md | Обзор пакета и референса |
| DECISIONS.md | Актуальный реестр решений, приоритеты, открытые вопросы |
| PRODUCT_SPEC.md | Продукт и требования, v0.5 overrides |
| PRESETS.md | Готовые инструменты, предметные механики и модель областей |
| ARCHITECTURE.md | Стек, модель, ADR, модули, порты |
| SECURITY.md | Шифрование, privacy, угрозы, hard LOCAL_ONLY |
| DISTRIBUTION.md | Direct APK / RuStore / Play / обновления |
| DESIGN.md | UX и дизайн, новые требования без правки HTML |
| DOCUMENTS_AND_SEARCH.md | Импорт, PDF/фото, версии, viewer, локальный OCR/FTS |
| QUICK_CAPTURE.md | Главная, покупки, задачи, напоминания и UX бюджет |
| FAMILY_PLUS.md | Будущий семейный доступ, ACL, приватность, конфликты |
| ROADMAP.md | Поэтапная разработка, ворота и Definition of Done |
| ACCEPTANCE.md | План приёмки native v0.5 (не результаты) |
| BACKLOG.md | Идеи, отклонённые варианты, история |
| AGENTS.md | Главные правила Astra, текущий запрет кода |
| ROLES.md | Роли и ответственность |
| HANDOFF.md | Текущая точка возобновления |
| TASK_LOG.md | Журнал задач и фактических проверок |
| UX_TESTS.md | Исторические UX-тесты v0.4 и ограничения |
| prompts/START_PROMPT.md | Стартовый промпт Astra |
| prompts/RESUME_PROMPT.md | Продолжение после лимита/нового чата |
| prompts/REVIEW_PROMPTS.md | Шаблоны задач и review для будущих фаз |
| prototype.html | Замороженный оригинал v0.4, 42 формы, UX only |
| first_launch.png | Исторический снимок пустого первого запуска |
| auto_screen.png, pets_screen.png | Снимки после тестового ввода |
| tests/test_flows.py, tests/test_presets.py | Исторические UX-тесты v0.4, не приложение |
| archive/LifeHub_v0.4.zip | Полный исходный пакет v0.4 |
| archive/LifeHub_v0.3.zip | Предыдущий архив, в нём v0.2 |
| archive/LifeHub_v0.2.zip | Исходный пакет v0.2, включая Word |
| MANIFEST.sha256 | Контрольные суммы файлов пакета (кроме себя) |
| .agents/skills/project-orchestration/SKILL.md | План, границы задачи, возобновление |
| .agents/skills/product-presets/SKILL.md | Области, типы объектов, пресеты |
| .agents/skills/ux-quick-capture/SKILL.md | UX быстрых действий и контекста |
| .agents/skills/android-architecture/SKILL.md | Native архитектура и адаптеры |
| .agents/skills/local-documents-search/SKILL.md | Документы, поиск, OCR, версии, viewer |
| .agents/skills/privacy-security/SKILL.md | Security review и privacy |
| .agents/skills/qa-performance/SKILL.md | Проверки и измерения |
| .agents/skills/release-distribution/SKILL.md | Release и обновления |
| .agents/skills/family-sync/SKILL.md | Будущий семейный sync |
| .agents/skills/documentation-handoff/SKILL.md | Карта, журнал, handoff |

## Рабочие документы после поставки v0.5
- PROJECT_CONTEXT.md — аудит, риски и шаги 1A. MANIFEST.sha256 отражает исходную поставку до обновления рабочих документов.

## Android alpha · 17.12.2026
- settings.gradle.kts, gradle.properties, gradlew, gradlew.bat, gradle/wrapper/ и app/build.gradle.kts — один Android-модуль и воспроизводимая конфигурация.
- app/src/main/AndroidManifest.xml и res/xml — декларации ОС, исключения резервирования. design/icons и res/drawable — 26 пар SVG и Android VectorDrawable. res/values и res/mipmap-anydpi-v26 — оформление запуска.
- app/src/main/java/dev/lifehub/ — MainActivity.kt и HubModel.kt для главной, domain/ для разбора ввода и проекции ТО, storage/ для Room, Keystore и шифрованного архива, archive/ для импорта и просмотра, alerts/ для локальных сигналов.
- app/schemas — схема Room. app/src/test и app/src/androidTest — доменные и инструментальные тесты.
- .gitignore — локальные исключения. .tools/ содержит SDK, AVD, Gradle, ключ debug, временные файлы и журналы только в подготовленной копии. Не публиковать. Архивы, HTML, PNG и старые Python-тесты остаются локально.
17.12.2026 · LifeHub.apk — копия для телефона. dev/lifehub/planner — календарь и редактор, areas — объекты и учёт, backup — шифрованный перенос, Settings — доступ. storage/SearchIndex, archive/PageText и assets/ocr — локальный поиск и модели с лицензиями. Схемы 3 и 4 включены.

## 17.12.2026 23:30 · Календарь и быстрый ввод
Theme.kt, Capture.kt, HubModel.kt, MainActivity.kt. Room 5 хранит черновик ввода вне задач. Тестовые AVD на S в .tools/avd.

## 17.12.2026 23:35 · Архив и перенос
domain/VersionPolicy, archive/VersionLabels, storage/RecoveryTest, backup/Validate. Копии содержат активный архив без корзины, системных ключей и черновика. Подключены зависимости UI-тестов.

## 27.12.2026 · Кандидат 1.0.0-beta.1
areas/Finance, MoneyPlan, Tiles и AreaStart, planner/Due, archive/Matches, схема 7, ui/NavigationTest и WorkflowTest, storage/SearchBudgetTest. tools/Stage-Phone.ps1 проверяет подпись и версию перед заменой APK.

## 27.12.2026 · Android 17 · 1.0.0-beta.1
History.kt формирует историю из записей, фактов и файлов. BETA_REPORT.md описывает результат, ограничения и настройку SDK. README.md содержит ссылку на LifeHub.apk.

## 27.12.2026 · Главная и быстрый ввод · 1.0.0-beta.2
MainActivity.kt — группы сроков и перенос. Capture.kt — подсказки и редактирование списка. History.kt — порядок фильтров. README и BETA_REPORT обновлены.

## 27.12.2026 · График, стикеры и семья · 1.0.0-beta.3
planner/WorkCalendar и RussianHolidays, WORK_CALENDAR.md, ShoppingNotes.kt, family/FamilyScreen и FamilyForms, storage/Household, схема 8 и ic_family.xml. FAMILY_PLUS.md описывает границу локальных профилей.

## 27.12.2026 · Покупки, цели, часы и сводки · 1.0.0-beta.4
ProductEditor и ShoppingBoard отвечают за списки и чек. HubModel.checkout привязывает позиции к одной операции. areas/Overview показывает сводки. archive/ArchiveFilters и PageControls помогают найти и открыть версию. planner/ShiftTimes и ShiftTimesEditor задают часы смен. Схема 9 включает данные покупок, интервалы и цели.

## 27.12.2026 · Бесплатные сценарии и инструменты
IDEAS.md, IDEAS_HOME.md и REUSE.md — банк идей и варианты повторного использования. ROLES.md, .codex/agents, .codex/config.toml и .agents/skills/service-parity — рабочая конфигурация проекта.

## 27.12.2026 · Меню и каталоги · 1.0.0-beta.5
MEALS.md, app/src/main/assets/*_official.tsv, MealCatalog, MealEngine, MealPlanner, MealPrices. PlannerState — поля расчётов в SQLCipher и LHB 10. Сценарий запускается из ShoppingBoard, транзакция в HubModel.

## 27.12.2026 · Финансы · бюджет до зарплаты
PAYDAY.md, areas/Payday.kt и PaydayPanel.kt. Используются факты, MoneyPlan, покупки и план payday через storage/PlannerState.kt.

## 27.12.2026 · График, прогноз и выплаты
planner/ShiftPay.kt, WagePanel.kt, ShiftCalendar, DayOverride.times, миграция и схема 11, WORK_CALENDAR.md, SERVICE_PATTERNS.md.

## 27.12.2026 · Недельные планы · 1.0.0-beta.6
SavedWeeks.kt и PlannerStateDao.weeks, MEALS.md. История по дате начала не меняет цены и остатки. В SERVICE_PATTERNS.md зафиксированы первоисточники и пределы сопоставления.

## 27.12.2026 · Запасы и чек · 1.0.0-beta.7
Pantry.kt и PantryScreen.kt ведут остатки и сроки в Покупках. MealEngine.kt и MealPrices.kt учитывают доступность по дням, MealPlanner.kt сохраняет порции и статус. ProductEditor.kt и HubModel.kt связывают чек с запасами. storage/PlannerState.kt, Entry.kt, LifeDatabase.kt и схема 12, backup/Portable.kt и Validate.kt сохраняют данные и проверяют перенос. Подробности в MEALS.md.

## 28.12.2026 · Финансы и обновления · beta.8
app/src/beta/ содержит BetaApp, UpdateJob, UpdateEngine, UpdatePanel, Installer и UpdateFeed. В main расположен интерфейс UpdateChannel. Подпись метаданных в tools/Write-PhoneFeed.ps1, проверка APK в tools/Stage-Phone.ps1. Сценарий в UPDATES.md. areas/Bills.kt и BillsPanel.kt, Finance.kt и AreaDao.kt ведут прогноз и оплату без изменения БД.

## 28.12.2026 · Проверка канала GitHub · beta.8
updates/beta.v1 — подписанный служебный файл GitHub. Закрепляет выпуск за отдельным коммитом APK. Хеши и проверка описаны в BETA_REPORT.md, протокол в UPDATES.md.

## 29.12.2026 · Рецепты из запасов · beta.9
PantryRecipes.kt содержит подбор, проверку количества, создание позиций и сравнение замен. RecipeWindow.kt отвечает за выбор, списание и открытие уже существующих покупок. PantryScreen.kt и ShoppingBoard.kt дают вход. HubModel.kt записывает один факт готовки или список за транзакцию. MealEngine.kt и MealPlanner.kt сохраняют фактические приёмы при генерации даже без предыдущего плана. См. MEALS.md.

## 29.12.2026 · Публикация beta.9 · 10009
BETA_REPORT.md фиксирует переходы Android 16 и 17 на beta.9 по двум путям. UPDATES.md — настройка на телефоне и порядок публикации. API 37.2 — LifeHub37 в .tools/avd.
