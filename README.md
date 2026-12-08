# FPS Boost — Fabric 1.21.11 (Yarn)

## Build di GitHub Codespaces
    unzip fpsboost-mod.zip && cd fpsboost
    bash build.sh

Jar hasil build: `build/libs/fpsboost-1.2.0.jar` (bukan yang `-sources`).
Download dari panel Explorer Codespaces (klik kanan > Download).

## Pasang
Taruh `fpsboost-1.2.0.jar` + Fabric API (1.21.11) di folder `mods` instance Fabric 1.21.11.

## Pakai
Right Shift atau ketik `/fpsboost` di chat. Config: `config/fpsboost.json`.

## Build lewat GitHub Actions
Unzip di root repo (`unzip -o fpsboost-mod.zip`), commit, push.
Buka tab Actions > "Build mod" > pilih run terbaru > Artifacts > fpsboost-jar.
