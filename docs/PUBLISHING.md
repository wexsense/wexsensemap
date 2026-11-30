# Публикация WexSense’s Minimap 1.1.8

## GitHub

1. Выложите исходники и `.github/workflows/build.yml` в репозиторий. Папки `run`, `logs`, `build`, `.gradle` и `.idea` содержат локальные данные и исключены из исходников.
2. Дождитесь успешной сборки GitHub Actions на JDK 25.
3. Создайте релиз `v1.1.8` с текстом из [CHANGELOG.md](../CHANGELOG.md). Приложите игровой `wexsensemap-1.1.8.jar`.

## Modrinth

Соберите выпуск командой `./gradlew --offline build`. Загрузите тот же `build/libs/wexsensemap-1.1.8.jar`, что и в релиз GitHub.

| Поле | Значение |
| --- | --- |
| Тип проекта | Mod |
| Название | WexSense’s Minimap |
| Короткое описание | Configurable minimap and world map with waypoints, route guidance, entity radar, and 3D chunk previews. |
| Описание | [Modrinth.md](Modrinth.md) |
| Версия и канал | `1.1.8`, Release |
| Minecraft и загрузчик | `1.21.11`, Fabric |
| Клиент и сервер | Client required, server unsupported |
| Лицензия | All Rights Reserved. Для поля Custom укажите [текст лицензии](../LICENSE). |
| Зависимости | Fabric API — Required. Mod Menu — Optional. |
| Основной файл | `build/libs/wexsensemap-1.1.8.jar` |
| Дополнительный файл | `wexsensemap-1.1.8-sources.jar` из `build/libs/` как Sources, при необходимости |

После создания страниц укажите их фактические URL в полях Sources и Issues. Для англоязычного списка изменений используйте раздел ниже. При заполнении страницы соблюдайте правила Modrinth об указании происхождения материалов и публикации изображений. [Правила контента Modrinth](https://modrinth.com/legal/rules)

### English changelog

- Fixed overlapping entity names on the minimap. Entity icons remain visible when there is no room for a label.
- Updated the license for new releases to All Rights Reserved.
