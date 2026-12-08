#!/usr/bin/env bash
set -e
set -x

if [ $# -ne 1 ]; then
  echo "Expected exactly 1 argument: <docker image>"
  exit 1
fi

IMAGE_NAME=$1
sudo chmod a+rwx -R "$HOME"

imageNamePattern="scala-native-testing:(.*)"
if [[ "$IMAGE_NAME" =~ $imageNamePattern ]]; then
  arch=${BASH_REMATCH[1]}
  . ci-docker/env/${arch}
else
  echo >&2 "$IMAGE_NAME is not regular testing image name"
  exit 1
fi

docker run --privileged --rm tonistiigi/binfmt --install all

# Reuse the image of a previous step or attempt, then the one published
# in REMOTE_IMAGE, build it when there is none, e.g. after a change to ci-docker
if ! docker image inspect "$IMAGE_NAME" > /dev/null 2>&1; then
  if [ -n "${REMOTE_IMAGE:-}" ] && docker pull "$REMOTE_IMAGE"; then
    docker tag "$REMOTE_IMAGE" "$IMAGE_NAME"
  else
    echo "Image not published, building locally"
    docker buildx build \
      -t ${IMAGE_NAME} \
      --build-arg BASE_IMAGE="$BASE_IMAGE" \
      --build-arg LLVM_VERSION="$LLVM_VERSION" \
      --build-arg IMAGE_NAME="${IMAGE_NAME}" \
      --label org.opencontainers.image.source="${GITHUB_SERVER_URL:-https://github.com}/${GITHUB_REPOSITORY:-scala-native/scala-native}" \
      ci-docker
    if [ "${PUBLISH_IMAGE:-}" = "true" ] && [ -n "${REMOTE_IMAGE:-}" ]; then
      docker tag "$IMAGE_NAME" "$REMOTE_IMAGE"
      docker push "$REMOTE_IMAGE" || echo "::warning::Failed to publish $REMOTE_IMAGE"
    fi
  fi
fi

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
