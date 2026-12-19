#!/bin/sh
set -eu
config="${CONFIG_RESOURCE:-production.conf}"
if [ "${1:-}" = migrate ]; then
  exec java -Dconfig.resource="$config" -cp 'conf:lib/*' Migrate
fi
exec bin/scala-backend-platform -Dconfig.resource="$config" -Dpidfile.path=/dev/null
