#!/bin/bash
set -e

./gradlew --stop
./gradlew bumpReleaseVersion
./gradlew release
