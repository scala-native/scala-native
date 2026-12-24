#!/bin/sh
# Prints, as KEY=VALUE lines for $GITHUB_ENV or `docker --env-file`, the
# environment that keeps CI downloads from being rate limited by Maven Central
# (https://central.sonatype.org/faq/429-error/): a mirror, a User-Agent of our
# own, and longer waits on HTTP 429.
#
# Usage: coursier-env.sh <dir> [<dir as seen by sbt>]
# The sbt launcher repositories file is written to <dir>, the second argument
# is its path inside a container. Prepends to an existing SBT_OPTS.
set -eu

dir=$1
sbtDir=${2:-$dir}
mirror=https://maven-central.storage-download.googleapis.com/maven2
# The sbt launcher word-splits SBT_OPTS, so no spaces
agent="Scala-Native-CI/1.0+https://github.com/scala-native/scala-native"

mkdir -p "$dir"
printf '[repositories]\n  local\n  maven-central-mirror: %s/\n  maven-central\n' "$mirror" > "$dir/sbt-launcher-repositories"
repos="$sbtDir/sbt-launcher-repositories"
if [ "${RUNNER_OS:-}" = "Windows" ] && [ "$#" -eq 1 ]; then repos=$(cygpath -m "$repos"); fi

# MAVEN_CENTRAL_MIRROR: see project/MavenMirror.scala
echo "MAVEN_CENTRAL_MIRROR=$mirror/"
echo "COURSIER_REPOSITORIES=ivy2Local|$mirror|central"
# Unlike Java properties, also read by the coursier shaded into sbt
echo "COURSIER_MAX_THROTTLE_WAIT=10min"
echo "COURSIER_MAX_HTTP_RETRY_AFTER=5min"
# The shaded coursier reads prefixed properties, see project/CoursierUserAgent.scala
echo "SBT_OPTS=-Dsbt.repository.config=$repos -Dcoursier.http.agent=$agent -Dlmcoursier.internal.shaded.coursier.http.agent=$agent ${SBT_OPTS:-}"
