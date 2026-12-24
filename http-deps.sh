#!/bin/sh
# Plain SDK builds and local previews use the same verified dependency files.
set -eu
dest=${1:?destination}
mkdir -p "$dest"
fetch() {
    jar="$dest/${1##*/}.jar"
    if [ ! -s "$jar" ]; then
        curl -fsSL --proto '=https' --proto-redir '=https' "https://repo.maven.apache.org/maven2/$1.jar" -o "$jar"
    fi
    printf '%s  %s\n' "$2" "$jar" | shasum -a 256 -c - >/dev/null
}
fetch com/squareup/okhttp3/okhttp/4.12.0/okhttp-4.12.0 b1050081b14bb7a3a7e55a4d3ef01b5dcfabc453b4573a4fc019767191d5f4e0
fetch com/squareup/okio/okio-jvm/3.6.0/okio-jvm-3.6.0 67543f0736fc422ae927ed0e504b98bc5e269fda0d3500579337cb713da28412
fetch org/jetbrains/kotlin/kotlin-stdlib/1.9.25/kotlin-stdlib-1.9.25 f9cdcdbff1f5de85380ae526977e683726c2aa42db1ed6e6e50ae89e496e95fd
