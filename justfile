# Format, lint and test
check:
    ./gradlew spotlessCheck :app:lintDebug :app:testDebugUnitTest

# Build the signed app as build/familienarchiv.apk
release:
    tools/release.sh

# Prepare an archive folder for the TV
prepare archive:
    python tools/prepare_archive.py "{{archive}}"
