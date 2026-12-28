# LUMA `.cube` 3D LUT Assets

Drop Adobe/Iridas 3D `.cube` files (`LUT_3D_SIZE` between `2` and `64`; `17` or `33` recommended) into this directory and reference them from any `LumaFilterPreset` in `LumaFilterCatalog.kt`:

```kotlin
LumaFilterPreset(
    id = "portra_lut",
    displayName = "Portra LUT",
    category = FilterCategory.FILM,
    defaultIntensity = 0.85f,
    lutAssetPath = "luts/portra_400.cube",
    lookProfile = FilterLookProfile(),
)
```

Supported `.cube` headers:
- `TITLE "..."`
- `LUT_3D_SIZE N` (R-fastest, G-middle, B-slowest RGB float triplets)
- `DOMAIN_MIN r g b` / `DOMAIN_MAX r g b`

`CubeLutLoader` caches parsed LUTs in an LRU cache, uploads them as OpenGL ES 2.0 `GL_TEXTURE_2D` horizontal strip atlases (`(N*N) x N` RGBA8888), and executes identical trilinear lookup across live camera preview, video recording, editor preview, full-resolution export, and `CpuFilterFallback`.
