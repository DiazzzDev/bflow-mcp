#!/bin/sh
set -eu

export PORT="${PORT:-8081}"
APP_JAR="${LAMBDA_TASK_ROOT:-.}/app.jar"

exec java -XX:+UseContainerSupport -XX:MaxRAMPercentage=75 -jar "$APP_JAR"
