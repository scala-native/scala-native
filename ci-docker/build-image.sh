#!/usr/bin/env bash
# Makes the test image available to the local Docker daemon: pulled from
# REMOTE_IMAGE when it is published there, built otherwise, e.g. after a change
# to ci-docker. With PUBLISH_IMAGE=true builds and pushes a missing REMOTE_IMAGE.
set -e
set -x

if [ $# -ne 1 ]; then
  echo "Expected exactly 1 argument: <docker image>"
  exit 1
fi

IMAGE_NAME=$1
imageNamePattern="scala-native-testing:(.*)"
if [[ "$IMAGE_NAME" =~ $imageNamePattern ]]; then
  arch=${BASH_REMATCH[1]}
  . ci-docker/env/${arch}
else
  echo >&2 "$IMAGE_NAME is not regular testing image name"
  exit 1
fi

build() {
  docker run --privileged --rm tonistiigi/binfmt --install all
  docker buildx build \
    -t ${IMAGE_NAME} \
    --build-arg BASE_IMAGE="$BASE_IMAGE" \
    --build-arg LLVM_VERSION="$LLVM_VERSION" \
    --build-arg IMAGE_NAME="${IMAGE_NAME}" \
    --label org.opencontainers.image.source="${GITHUB_SERVER_URL:-https://github.com}/${GITHUB_REPOSITORY:-scala-native/scala-native}" \
    ci-docker
}

if [ "${PUBLISH_IMAGE:-}" = "true" ]; then
  if docker manifest inspect "${REMOTE_IMAGE:?}" > /dev/null 2>&1; then
    echo "$REMOTE_IMAGE is already published"
  else
    build
    docker tag "$IMAGE_NAME" "$REMOTE_IMAGE"
    docker push "$REMOTE_IMAGE"
  fi
# Reuse the image of a previous step or attempt
elif ! docker image inspect "$IMAGE_NAME" > /dev/null 2>&1; then
  if [ -n "${REMOTE_IMAGE:-}" ] && docker pull "$REMOTE_IMAGE"; then
    docker tag "$REMOTE_IMAGE" "$IMAGE_NAME"
  else
    echo "Image not published, building locally"
    build
  fi
fi
