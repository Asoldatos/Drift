#!/bin/sh
# Renders scenes at the centre and the four extremes: ./debug.sh photos/a.jpg photos/b.jpg   (images go to debug-out/)
cd "$(dirname "$0")" && ./gradlew -q :tools:installDist && JAVA_OPTS="-Xmx3g --enable-native-access=ALL-UNNAMED" LIBGL_ALWAYS_SOFTWARE=1 EGL_PLATFORM=surfaceless tools/build/install/tools/bin/tools app/src/main/assets/models debug-out "$@"
