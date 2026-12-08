# FPS Boost — Fabric 1.21.11 (Yarn)

## Build di GitHub Codespaces
    unzip fpsboost-mod.zip && cd fpsboost
    bash build.sh

Jar hasil build: `build/libs/fpsboost-1.3.0.jar` (bukan yang `-sources`).
Download dari panel Explorer Codespaces (klik kanan > Download).

## Pasang
Taruh `fpsboost-1.3.0.jar` + Fabric API (1.21.11) di folder `mods` instance Fabric 1.21.11.

## Pakai
Right Shift atau ketik `/fpsboost` di chat. Config: `config/fpsboost.json`.

## Build lewat GitHub Actions
Unzip di root repo (`unzip -o fpsboost-mod.zip`), commit, push.
Buka tab Actions > "Build mod" > pilih run terbaru > Artifacts > fpsboost-jar.

## Musik + lirik
Taruh lagu `.ogg` (format Vorbis) di folder `fpsboost/music/` di folder game.
Lirik opsional: file `.lrc` dengan nama sama, mis. `lagu.ogg` + `lagu.lrc`.
Contoh isi .lrc:
    [00:12.50]Baris lirik pertama
    [00:17.00]Baris lirik kedua
Buka tab Music di UI (`/fpsboost`) untuk memutar.

## Profil texture pack
Tab Texture: FPS, CPVP, SwordPvP, Custom. Tiap profil membuat zip sendiri di `resourcepacks/`.
