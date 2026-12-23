#!/usr/bin/env bash
# Disposable local test stack. Never point this at a live database.
set -eu
project="twiggy-check-$$"
pg="$project-db"
web="$project-web"
cleanup() {
  docker rm -f "$web" "$pg" >/dev/null 2>&1 || true
  docker network rm "$project" >/dev/null 2>&1 || true
}
trap cleanup EXIT
export POSTGRES_PASSWORD="$(openssl rand -hex 24)"
export DB_PASSWORD="$POSTGRES_PASSWORD"
docker build --tag "$project" .
docker network create "$project" >/dev/null
docker run --detach --network "$project" --name "$pg" -e POSTGRES_PASSWORD postgres:16 >/dev/null
for i in {1..30}; do
  if docker exec "$pg" pg_isready -U postgres -h 127.0.0.1 >/dev/null; then break; fi
  sleep 1
done
docker run --detach --name "$web" --network "$project" -p 127.0.0.1:8080:8080 \
  -e DB_URL="jdbc:postgresql://$pg:5432/postgres" -e DB_USER=postgres \
  -e DB_PASSWORD -e COOKIE_SECURE=false "$project" >/dev/null
if ! curl -fsS --retry 18 --retry-delay 3 --retry-connrefused http://127.0.0.1:8080/api/options >/dev/null; then
  docker logs "$web"
  exit 1
fi
mkdir -p backend/src/main/resources/catalogue
docker cp "$web:/app/twiggy.jar" "/tmp/$project.jar"
unzip -jo "/tmp/$project.jar" 'BOOT-INF/classes/catalogue/*.json' -d backend/src/main/resources/catalogue
rm "/tmp/$project.jar"
python3 scripts/check.py
python3 scripts/evaluate.py
