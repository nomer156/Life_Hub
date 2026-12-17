---
name: release-distribution
description: "Прямые APK-обновления, RuStore/Play, подписи, CI, версии и восстановление. Использовать при подготовке релиза."
---
# release-distribution

## Когда применять
Прямые APK-обновления, RuStore/Play, подписи, CI, версии и восстановление. Использовать при подготовке релиза.

## Прочитать перед работой
DISTRIBUTION.md, SECURITY.md, ARCHITECTURE.md, ROADMAP.md, ACCEPTANCE.md.

## Порядок
Перед релизом перепроверить актуальные политики и Android verification, channel flavors, package ID/signing lineage, manifest, versionCode, signed metadata, digest, downgrade, N-1 migrations. Проверить лицензии/SBOM и тесты, отсутствие секретов, доступность локальных данных без сети. Не подписывать, не публиковать, не создавать платные ресурсы без явного согласия.

## Результат и ограничения
Release checklist, факты проверки и блокеры; план rollback через исправленный upgrade, без обхода магазина и обещаний silent update.

Всегда соблюдать DECISIONS.md и текущий HANDOFF. Навык не расширяет разрешения владельца.
