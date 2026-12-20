#!/bin/sh
cd "$(git rev-parse --show-toplevel)" || exit 1
git config core.hooksPath hooks
echo "git hooks installed from ./hooks"
