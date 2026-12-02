#!/usr/bin/env bash
# Keep the old command working for existing local workflows.
set -euo pipefail

exec "$(dirname "${BASH_SOURCE[0]}")/build-testing-apk.sh" "$@"
