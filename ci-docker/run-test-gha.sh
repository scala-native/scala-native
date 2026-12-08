#!/usr/bin/env bash
set -e
set -x

if [ $# -ne 1 ]; then
  echo "Expected exactly 1 argument: <docker image>"
  exit 1
fi

IMAGE_NAME=$1
sudo chmod a+rwx -R "$HOME"

ci-docker/build-image.sh "$IMAGE_NAME"
docker run --privileged --rm tonistiigi/binfmt --install all

# Share the Coursier cache and sbt content store with the host,
# the container runs as root
CacheDir=$HOME/.cache
IvyDir=$HOME/.ivy2
SbtDir=$HOME/.sbt
mkdir -p $CacheDir $IvyDir $SbtDir
# Coursier caches failed downloads, clear them before each attempt,
# files written by the container are owned by root
sudo find "$CacheDir/coursier" -name '*.error' -delete 2>/dev/null || true

CoursierEnv=$(mktemp)
SBT_OPTS="-Dsbt.log.noformat=false" scripts/ci/coursier-env.sh "$SbtDir" /root/.sbt > "$CoursierEnv"

docker run --rm \
  --mount type=bind,source=$CacheDir,target=/root/.cache \
  --mount type=bind,source=$SbtDir,target=/root/.sbt \
  --mount type=bind,source=$IvyDir,target=/root/.ivy2 \
  --mount type=bind,source=$PWD,target=/home/scala-native/scala-native \
  -e TEST_COMMAND="$TEST_COMMAND" \
  --env-file "$CoursierEnv" \
  -e SCALANATIVE_MODE="$SCALANATIVE_MODE" \
  -e SCALANATIVE_GC="$SCALANATIVE_GC" \
  -e SCALANATIVE_LTO="${SCALANATIVE_LTO:-none}" \
  -e SCALANATIVE_TEST_PREFETCH_DEBUG_INFO=1 \
  -e GC_MAXIMUM_HEAP_SIZE=1G \
  -e TERM=xterm-256color \
  -e JANSI_FORCE=true \
  -i "${IMAGE_NAME}"
