#!/usr/bin/env bash
set -euo pipefail

# Install OpenJDK 11 (required for AGP 7.2.2 / Gradle 7.5 / Chaquopy 12.0.1)
if [ ! -d /usr/lib/jvm/java-11-openjdk-amd64 ]; then
  sudo DEBIAN_FRONTEND=noninteractive apt-get update -qq
  sudo DEBIAN_FRONTEND=noninteractive apt-get install -y -qq openjdk-11-jdk-headless
fi

SDK_DIR="${ANDROID_HOME:-/opt/android-sdk}"

# Persist JAVA_HOME and Android SDK paths idempotently in ~/.bashrc
touch ~/.bashrc
sed -i '/case \$- in/,/esac/d' ~/.bashrc 2>/dev/null || true
for line in \
  'export JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64' \
  'export PATH="$JAVA_HOME/bin:$PATH"' \
  "export ANDROID_HOME=${SDK_DIR}" \
  "export ANDROID_SDK_ROOT=${SDK_DIR}"; do
  grep -qxF "$line" ~/.bashrc || echo "$line" >> ~/.bashrc
done

export JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64
export PATH="$JAVA_HOME/bin:$PATH"
export ANDROID_HOME="$SDK_DIR"
export ANDROID_SDK_ROOT="$SDK_DIR"

# Install Android SDK packages required by :app, :player, :quickjs, and :pyramid
SDKMANAGER="$SDK_DIR/cmdline-tools/latest/bin/sdkmanager"
if [ -x "$SDKMANAGER" ]; then
  MISSING=()
  [ -d "$SDK_DIR/platforms/android-33" ] || MISSING+=("platforms;android-33")
  [ -d "$SDK_DIR/build-tools/30.0.3" ] || MISSING+=("build-tools;30.0.3")
  if [ "${#MISSING[@]}" -gt 0 ]; then
    { yes || true; } | "$SDKMANAGER" --sdk_root="$SDK_DIR" "${MISSING[@]}" >/dev/null
  fi
fi

# Chaquopy 12.0.1 in :pyramid reads sdk.dir directly from local.properties
if [ ! -f local.properties ]; then
  printf 'sdk.dir=%s\n' "$SDK_DIR" > local.properties
fi

# Avoid Maven Central HTTP 429 rate limits on shared cloud IPs by using
# Google's official Maven Central mirror ahead of repo.maven.apache.org and
# plugins.gradle.org (which 303-redirects to repo.maven.apache.org).
mkdir -p ~/.gradle/init.d
if [ ! -f ~/.gradle/init.d/mirrors.gradle ]; then
  cat > ~/.gradle/init.d/mirrors.gradle << 'EOF'
def gcsCentral = 'https://maven-central.storage-download.googleapis.com/maven2/'

def rewriteRepos = { repos ->
    repos.all { repo ->
        if (repo instanceof org.gradle.api.artifacts.repositories.MavenArtifactRepository) {
            def url = repo.url.toString()
            if (url.startsWith('https://repo.maven.apache.org/maven2')) {
                repo.url = url.replaceFirst('^https://repo\\.maven\\.apache\\.org/maven2/?', gcsCentral)
            } else if (url.startsWith('https://plugins.gradle.org/m2')) {
                repo.url = gcsCentral
            }
        }
    }
}

gradle.allprojects { proj ->
    rewriteRepos(proj.buildscript.repositories)
    rewriteRepos(proj.repositories)
    proj.afterEvaluate {
        if (!proj.buildscript.repositories.any { it instanceof org.gradle.api.artifacts.repositories.MavenArtifactRepository && it.url.toString().contains('plugins.gradle.org') }) {
            proj.buildscript.repositories.maven { url = 'https://plugins.gradle.org/m2/' }
        }
    }
}
EOF
fi

# Pre-warm Gradle 7.5 wrapper and dependencies, and verify the javaDebug APK builds
bash ./gradlew :app:assembleJavaDebug --console=plain
