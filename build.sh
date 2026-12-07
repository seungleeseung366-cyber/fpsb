#!/usr/bin/env bash
# Jalankan di GitHub Codespaces:  bash build.sh
set -e
cd "$(dirname "$0")"

# Pastikan Java 21+
JV=$(java -version 2>&1 | head -1 | sed -E 's/.*"([0-9]+).*/\1/')
if [ "${JV:-0}" -lt 21 ]; then
  echo ">> Java $JV terdeteksi, memasang Java 21 lewat sdkman..."
  source "$HOME/.sdkman/bin/sdkman-init.sh"
  sdk install java 21.0.8-tem || sdk install java 21.0.5-tem
  sdk use java 21.0.8-tem 2>/dev/null || true
fi

# Buat Gradle wrapper kalau belum ada (butuh perintah `gradle` sekali saja)
if [ ! -f gradle/wrapper/gradle-wrapper.jar ]; then
  if ! command -v gradle >/dev/null 2>&1; then
    echo ">> Memasang Gradle lewat sdkman..."
    source "$HOME/.sdkman/bin/sdkman-init.sh"
    sdk install gradle 9.2.1
  fi
  gradle wrapper --gradle-version 9.2.1
fi

chmod +x gradlew
./gradlew build

echo
echo "SELESAI. Ambil jar ini (tanpa -sources):"
ls -1 build/libs/*.jar | grep -v sources
