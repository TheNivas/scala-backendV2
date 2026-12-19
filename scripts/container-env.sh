#!/bin/sh
# Source in the shell that launches Docker and sbt.
if [ "$(uname -s)" = Darwin ]; then
  export DOCKER_HOST="unix://${COLIMA_HOME:-$HOME/.colima}/${COLIMA_PROFILE:-default}/docker.sock"
  unset DOCKER_CONTEXT
  export TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock
  export TESTCONTAINERS_HOST_OVERRIDE=127.0.0.1
fi
export CONTAINERS=true
docker info --format 'Docker {{.ServerVersion}} on {{.OperatingSystem}} ({{.Architecture}})'
