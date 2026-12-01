# Third-party notices

The original materials of WexSense's Minimap are covered by the project license. The components listed below retain their own licenses. Their full notices are in [`src/main/resources/META-INF/licenses/`](src/main/resources/META-INF/licenses/) in the source repository and `META-INF/licenses/` in both JARs.

## Shaders

| Source | Author and license | Files in the mod |
| --- | --- | --- |
| [ReGlass, revision `352a67f8`](https://github.com/RedxAx/ReGlass/tree/352a67f8ccfbfaa709f60cc354d26ca4a5f3af78) | Copyright © 2025 ReStudio By RedxAx, MIT (`ReGlass.txt`) | `reglass_blur.glsl` adapts the Gaussian blur in `blur.fsh` for a cropped backdrop. `reglass_rounding.glsl` adapts the rounded-box distance in `liquid_glass_gui.fsh` for the world map plate. |
| [Minecraft Render Enhancer 2D, `v1.1-1.21.5`](https://github.com/sxmurxy0/Minecraft-Render-Enhancer-2D-1.21/tree/v1.1-1.21.5) | Copyright © 2026 sxmurxy0, MIT (`MRE2D.txt`) | `mre_rounding.glsl` extracts `rdist` from `common.glsl` for map edges and badges. |
| [msdfgen, `v1.12.1`](https://github.com/Chlumsky/msdfgen/tree/v1.12.1#using-a-multi-channel-distance-field) | Copyright © 2014–2025 Viktor Chlumsky, MIT (`msdfgen-MIT.txt`) | `msdf_font.fsh` adapts the example for reconstructing a signed distance and screen-pixel range. |

## Fonts and the HUD atlas

- **Inter 4.1** by The Inter Project Authors (copyright © 2016), SIL Open Font License 1.1 (`Inter.txt`). The mod includes `inter_regular.ttf` and `inter_bold.ttf`. [Inter 4.1 release](https://github.com/rsms/inter/releases/tag/v4.1)
- **IBM Plex Sans** by IBM Corp. (copyright © 2017, Reserved Font Name “Plex”), SIL Open Font License 1.1 (`IBM-Plex-Sans.txt`). Four Cyrillic glyphs from the font are included in the atlas. [IBM Plex source revision](https://github.com/IBM/plex/tree/2e90fe366fdc27c12682db13e5aa20ded3d90908)
- **HUD atlas** (`inter_hud.png` and `inter_hud.json`) combines Inter SemiBold with four IBM Plex Sans fallback glyphs. It was generated with Viktor Chlumsky's MIT-licensed msdf-atlas-gen 1.4 at 48 pixels per em and distance range 4. The image and metrics are distributed under the fonts' SIL Open Font License 1.1. [msdf-atlas-gen 1.4](https://github.com/Chlumsky/msdf-atlas-gen/tree/v1.4)
- **Radar atlas** (`inter_radar_bold.png` and `inter_radar_bold.json`) uses the bundled Inter Bold font and the same four IBM Plex Sans fallback glyphs, with the same generator, scale, distance range, and licenses as the HUD atlas.

## Icons

The GUI and HUD include PNG adaptations of Lucide icons. The full ISC notice for Lucide Icons and Contributors and the MIT notice for icons derived from Cole Bemis's Feather project are in `Lucide.txt`. `Lucide-legacy.txt` and `Feather.txt` preserve the notices accompanying the earlier PNG assets. [Lucide license](https://github.com/lucide-icons/lucide/blob/57d236ffbbf228b9c318f4aa6fcef95b6336899a/LICENSE)

| Mod asset (under `textures/gui/sprites/`) | Lucide icon |
| --- | --- |
| `hud/diamond.png` | [diamond](https://lucide.dev/icons/diamond) |
| `hud/plus.png`, `world_map/plus.png` | [plus](https://lucide.dev/icons/plus) |
| `world_map/minus.png` | [minus](https://lucide.dev/icons/minus) |
| `world_map/close.png` | [x](https://lucide.dev/icons/x) |
| `world_map/cave.png` | [gem](https://lucide.dev/icons/gem) |
| `world_map/coordinates.png` | [move-3d](https://lucide.dev/icons/move-3d) |
| `world_map/follow.png` | [mouse-pointer-2](https://lucide.dev/icons/mouse-pointer-2) |
| `world_map/settings.png` | [settings](https://lucide.dev/icons/settings) |
| `world_map/worlds.png` | [map](https://lucide.dev/icons/map) |

The mod icon is `assets/wexsensemap/icon.png`. The player heading arrow is `hud/navigation.png`. The death marker is drawn in `skull.svg` and rendered from `skull.png`.

## Build tools and external dependencies

The source repository includes the Gradle Wrapper scripts and JAR under Apache-2.0. The [wrapper license](gradle/wrapper/LICENSE) accompanies these files. [Gradle](https://github.com/gradle/gradle)

The mod runs on Minecraft and uses its textures and rendering interfaces at runtime. Fabric Loader and Fabric API are external Apache-2.0 dependencies. Mod Menu is an optional external integration. Loom and the official Mojang mappings are resolved for development and builds. The mod JAR distributes the mod classes and resources. [Minecraft EULA](https://www.minecraft.net/en-us/eula) · [Fabric Loader](https://github.com/FabricMC/fabric-loader) · [Fabric API](https://github.com/FabricMC/fabric) · [Mod Menu](https://github.com/TerraformersMC/ModMenu) · [Fabric Loom](https://github.com/FabricMC/fabric-loom)
