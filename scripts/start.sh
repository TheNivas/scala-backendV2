#!/bin/sh
set -eu
config="${CONFIG_RESOURCE:-production.conf}"
if [ "$config" = compose.conf ]; then
  : "${PLAY_SECRET_KEY:?missing PLAY_SECRET_KEY}" "${POSTGRES_PASSWORD:?missing POSTGRES_PASSWORD}"
  if [ "${1:-}" != migrate ]; then
    : "${JWT_SECRET_BASE64:?missing JWT_SECRET_BASE64}"
  fi
fi
if [ "${1:-}" = migrate ]; then
  exec java -Dconfig.resource="$config" -cp 'conf:lib/*' Migrate
fi
exec bin/scala-backend-platform -Dconfig.resource="$config" -Dpidfile.path=/dev/null
