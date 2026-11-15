#!/usr/bin/env bash
set -euo pipefail

readonly minio_commit="07c3a429bfed433e49018cb0f78a52145d4bedeb"
readonly archive_sha256="8819e3e7817e46b7b3798f8f200ead208562e571563c2e040352378031abe9f2"
readonly image_tag="property-agent-minio-test:07c3a429bfed"

if ! go_version="$(GOTOOLCHAIN=local go env GOVERSION 2>/dev/null)" || [[ "$go_version" != "go1.24.2" ]]; then
  printf 'MinIO test image build requires Go 1.24.2; found %s\n' "${go_version:-unavailable}" >&2
  exit 1
fi

temporary_root="${RUNNER_TEMP:-${TMPDIR:-/tmp}}"
if [[ ! -d "$temporary_root" ]]; then
  printf 'Temporary root is not an existing directory: %s\n' "$temporary_root" >&2
  exit 1
fi
temporary_root="$(cd -P -- "$temporary_root" && pwd -P)"
readonly temporary_root

created_build_dir="$(mktemp -d "${temporary_root}/property-agent-minio-test.XXXXXX")"
build_dir="$(cd -P -- "$created_build_dir" && pwd -P)"
if [[ "$(dirname -- "$build_dir")" != "$temporary_root" || "$(basename -- "$build_dir")" != property-agent-minio-test.* ]]; then
  printf 'Created build directory is outside the expected temporary root: %s\n' "$build_dir" >&2
  exit 1
fi
readonly build_dir

cleanup_build_dir() {
  [[ -n "${build_dir:-}" && -d "$build_dir" ]] || return 0

  local resolved_build_dir
  resolved_build_dir="$(cd -P -- "$build_dir" && pwd -P)" || {
    printf 'Refusing to remove unresolved build directory: %s\n' "$build_dir" >&2
    return 1
  }
  if [[ "$resolved_build_dir" != "$build_dir" \
      || "$(dirname -- "$resolved_build_dir")" != "$temporary_root" \
      || "$(basename -- "$resolved_build_dir")" != property-agent-minio-test.* ]]; then
    printf 'Refusing to remove build directory outside its validated temporary path: %s\n' "$resolved_build_dir" >&2
    return 1
  fi

  rm -rf -- "$resolved_build_dir"
}
trap cleanup_build_dir EXIT

source_dir="$build_dir/source"
image_context="$build_dir/image-context"
archive="$build_dir/minio-source.tar.gz"
mkdir -p "$source_dir" "$image_context"

curl --fail --location --silent --show-error \
  "https://codeload.github.com/minio/minio/tar.gz/${minio_commit}" \
  --output "$archive"
printf '%s  %s\n' "$archive_sha256" "$archive" | sha256sum --check --status
tar --extract --gzip --file "$archive" --directory "$source_dir" --strip-components=1 --no-same-owner

(
  cd "$source_dir"
  CGO_ENABLED=0 GOTOOLCHAIN=local GOOS=linux GOARCH=amd64 \
    go build -mod=readonly -tags=kqueue -trimpath -o "$image_context/minio" .
)

# This isolated test-only image is built from MinIO's signed release source commit.
# It replaces the unavailable upstream OCI tag only for the MinIO SDK integration test.
docker build --platform=linux/amd64 --tag "$image_tag" --file - "$image_context" <<'DOCKERFILE'
FROM scratch
COPY minio /minio
VOLUME ["/data"]
ENTRYPOINT ["/minio"]
DOCKERFILE
