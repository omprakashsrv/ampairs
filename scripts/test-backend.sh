#!/usr/bin/env bash
# A throwaway backend for testing the app by hand or by an agent. See docs/guides/device-testing.md
#
#   scripts/test-backend.sh start   build this checkout and start it with an empty database
#   scripts/test-backend.sh down    stop only the server, as if it had an outage
#   scripts/test-backend.sh up      start the server again with the same data
#   scripts/test-backend.sh stop    stop everything and delete the data
#
# It never uses the development database, listens on this computer only, and gets none of your environment
# variables or cloud logins, so it cannot send messages or reach a real service.
set -euo pipefail

PORT="${TEST_BACKEND_PORT:-8099}"
CONTAINER="ampairs-test-db-$PORT"
REPO="$(cd "$(dirname "$0")/.." && pwd)"
DIR="${TMPDIR:-/tmp}"
DIR="${DIR%/}/ampairs-test-backend-$PORT"
URL="http://localhost:$PORT"

is_running() { [ -f "$DIR/pid" ] && kill -0 "$(cat "$DIR/pid")" 2>/dev/null; }

down() {
  if is_running; then
    kill "$(cat "$DIR/pid")"
    for _ in $(seq 30); do is_running || break; sleep 1; done
    if is_running; then kill -9 "$(cat "$DIR/pid")"; fi
  fi
  rm -f "$DIR/pid"
}

up() {
  [ -f "$DIR/app.jar" ] || { echo "Nothing to start: run '$0 start' first" >&2; exit 1; }
  if is_running; then echo "Already running at $URL"; return; fi
  if curl -s -o /dev/null "$URL"; then echo "Port $PORT is used by something else" >&2; exit 1; fi
  local java="java" db_port
  if [ -n "${JAVA_HOME:-}" ]; then java="$JAVA_HOME/bin/java"; fi
  db_port="$(docker port "$CONTAINER" 5432/tcp | head -1 | sed 's/.*://')"
  cd "$DIR"
  # env -i: nothing from this shell. A separate home folder: no cloud logins from the real one.
  env -i PATH="$PATH" HOME="$DIR/home" \
    DB_URL="jdbc:postgresql://localhost:$db_port/test" DB_USERNAME=test DB_PASSWORD=test \
    RECAPTCHA_ENABLED=false RATE_LIMITING_ENABLED=false FIREBASE_ENABLED=false \
    SMS_MSG91_ENABLED=false SMS_AWS_SNS_ENABLED=false AWS_SNS_ENABLED=false \
    AWS_ACCESS_KEY=test AWS_SECRET_KEY=test AWS_EC2_METADATA_DISABLED=true \
    LOCAL_STORAGE_PATH="$DIR/storage" LOCAL_STORAGE_URL_BASE="http://10.0.2.2:$PORT/files" \
    nohup "$java" -Duser.home="$DIR/home" -jar app.jar \
      --server.port="$PORT" --server.address=127.0.0.1 --ampairs.aws.sns.enabled=false \
      >> server.log 2>&1 < /dev/null &
  echo $! > "$DIR/pid"
  for _ in $(seq 180); do
    if ! is_running; then break; fi
    if curl -s -o /dev/null "$URL"; then
      echo "Running at $URL (from the Android emulator: http://10.0.2.2:$PORT)"
      echo "Log in with any phone number and the code 123456. Log: $DIR/server.log"
      return
    fi
    sleep 1
  done
  echo "The server did not start. Last lines of $DIR/server.log:" >&2
  tail -30 "$DIR/server.log" >&2
  down
  exit 1
}

stop() {
  down
  docker rm -f -v "$CONTAINER" >/dev/null 2>&1 || true
  rm -rf "$DIR"
}

start() {
  docker info >/dev/null 2>&1 || { echo "Docker is not running" >&2; exit 1; }
  stop
  mkdir -p "$DIR/home"
  # First, so that the database gets ready during the build.
  docker run -d --name "$CONTAINER" --platform linux/amd64 -p 127.0.0.1::5432 \
    -e POSTGRES_DB=test -e POSTGRES_USER=test -e POSTGRES_PASSWORD=test postgis/postgis:17-3.5 >/dev/null
  (cd "$REPO" && ./gradlew :ampairs_service:bootJar --console=plain -q)
  local jar
  jar="$(ls -t "$REPO"/ampairs_service/build/libs/*.jar | grep -v -- '-plain.jar' | head -1)"
  cp "$jar" "$DIR/app.jar"
  # Over TCP: while it sets itself up, the image runs a temporary server that only listens on a socket.
  for _ in $(seq 90); do
    if docker exec "$CONTAINER" pg_isready -q -h 127.0.0.1 -U test -d test; then up; return; fi
    sleep 1
  done
  echo "The database did not start" >&2
  exit 1
}

case "${1:-}" in
  start) start ;;
  up) up ;;
  down) down; echo "Server down, data kept" ;;
  stop) stop; echo "Stopped and deleted" ;;
  *) sed -n '2,10p' "$0" | sed 's/^# \{0,1\}//'; exit 2 ;;
esac
