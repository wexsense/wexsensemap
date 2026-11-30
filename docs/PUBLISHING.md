# Публикация WexSense’s Minimap 1.1.7

## GitHub

1. Выложите исходники и `.github/workflows/build.yml` в репозиторий. Папки `run`, `logs`, `build`, `.gradle` и `.idea` содержат локальные данные и исключены из исходников.
2. Дождитесь успешной сборки GitHub Actions на JDK 25.
3. Создайте релиз `v1.1.7` с текстом из [CHANGELOG.md](../CHANGELOG.md). Приложите `wexsensemap-1.1.7.jar`, `wexsensemap-1.1.7-sources.jar` и `SHA256SUMS.txt`. Для игры нужен первый JAR.

## Modrinth

Соберите выпуск командой `./gradlew --offline build`. Загрузите тот же `build/libs/wexsensemap-1.1.7.jar`, что и в релиз GitHub.

| Поле | Значение |
| --- | --- |
| Тип проекта | Mod |
| Название | WexSense’s Minimap |
| Короткое описание | Configurable minimap and world map with waypoints, route guidance, entity radar, and 3D chunk previews. |
| Описание | [Modrinth.md](Modrinth.md) |
| Версия и канал | `1.1.7`, Release |
| Minecraft и загрузчик | `1.21.11`, Fabric |
| Клиент и сервер | Client required, server unsupported |
| Лицензия | CC0-1.0 |
| Зависимости | Fabric API — Required. Mod Menu — Optional. |
| Основной файл | `build/libs/wexsensemap-1.1.7.jar` |
| Дополнительный файл | `wexsensemap-1.1.7-sources.jar` из `build/libs/` как Sources, при необходимости |

После создания страниц укажите их фактические URL в полях Sources и Issues. Для англоязычного списка изменений используйте раздел ниже. При заполнении страницы соблюдайте правила Modrinth об указании происхождения материалов и публикации изображений. [Правила контента Modrinth](https://modrinth.com/legal/rules)

### English changelog

- Added rotatable 3×3 chunk previews, vertical cuts, and a disk archive for explored chunks and dimensions.
- Fixed glass transparency in 3D previews and restored the minimap’s glass background over voids and bottomless cave slices.
- Ctrl + scroll now moves cave and 3D cuts one block at a time. Manual cave mode starts off when opening the world map.
- Improved terrain filtering, kept waypoint and death markers visible with chat open, and updated all three player heading styles.
- Made full 3D snapshot recording optional, compressed air-heavy snapshots, and added cache size to the Clear Map Cache button.
- Shift + drag pans the 3D preview. New waypoints use randomly selected brightness, and the marker glyph matches its outline.
- Modrinth and GitHub use the same client JAR.
- With radar enabled, a chat line containing `asurankascs` hides only `1WantNEKO` from the minimap until reconnecting.
