#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
PJL_DIR="$ROOT_DIR/dev/pjl-credito"

# Ensure non-interactive shells source ~/.bashrc PATH exports
if [ -f "$HOME/.bashrc" ]; then
  sed -i '/case \$- in/,/esac/d' "$HOME/.bashrc" 2>/dev/null || true
fi
mkdir -p "$HOME/.local/bin"
grep -qxF 'export PATH="$HOME/.local/bin:$PATH"' "$HOME/.bashrc" 2>/dev/null \
  || echo 'export PATH="$HOME/.local/bin:$PATH"' >> "$HOME/.bashrc"
export PATH="$HOME/.local/bin:$PATH"

# Create local development .env if missing
if [ -f "$PJL_DIR/.env.example" ] && [ ! -f "$PJL_DIR/.env" ]; then
  cp "$PJL_DIR/.env.example" "$PJL_DIR/.env"
fi

# Configure Google Maven Central mirror to avoid HTTP 429 rate limits on shared cloud NAT IPs
mkdir -p "$HOME/.gradle/init.d"
cat <<'EOF' > "$HOME/.gradle/init.d/maven-mirror.gradle"
def mirrorUrl = "https://maven-central.storage-download.googleapis.com/maven2"

def prependMirror = { repos ->
    def existing = repos.findByName("GoogleMavenCentralMirror")
    if (existing == null) {
        def repo = repos.maven {
            name = "GoogleMavenCentralMirror"
            url = mirrorUrl
        }
        repos.remove(repo)
        repos.addFirst(repo)
    }
}

gradle.settingsEvaluated { settings ->
    def repos = settings.pluginManagement.repositories
    if (repos.isEmpty()) {
        repos.gradlePluginPortal()
    }
    prependMirror(repos)
}

allprojects {
    buildscript {
        repositories.all { repo ->
            if (repo instanceof MavenArtifactRepository && repo.url.toString().contains("repo.maven.apache.org")) {
                repo.url = mirrorUrl
            }
        }
        prependMirror(repositories)
    }
    repositories.all { repo ->
        if (repo instanceof MavenArtifactRepository && repo.url.toString().contains("repo.maven.apache.org")) {
            repo.url = mirrorUrl
        }
    }
    prependMirror(repositories)
}
EOF

echo "==> Installing web-trx dependencies"
(cd "$PJL_DIR/web-trx" && npm ci --ignore-scripts --no-audit --no-fund)

echo "==> Installing app-socio dependencies"
(cd "$PJL_DIR/app-socio" && npm ci --ignore-scripts --no-audit --no-fund)

echo "==> Installing Python dependencies for scoring-ml and test scripts"
PIP_EXTRA_FLAGS=()
if python3 -m pip install --help 2>/dev/null | grep -q -- "--break-system-packages"; then
  PIP_EXTRA_FLAGS+=(--break-system-packages)
fi
python3 -m pip install --user "${PIP_EXTRA_FLAGS[@]}" --no-input --disable-pip-version-check \
  -r "$PJL_DIR/scoring-ml/requirements-dev.lock" \
  -r "$PJL_DIR/tests/scripts/requirements.lock"

echo "==> Resolving core-api Gradle dependencies"
(cd "$PJL_DIR/core-api" && ./gradlew --no-daemon -q dependencies >/dev/null)

echo "==> Environment setup complete"
