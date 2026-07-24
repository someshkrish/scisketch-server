#!/bin/sh
set -e

if [ -n "$JWT_KEYSTORE_BASE64" ]; then
  echo "$JWT_KEYSTORE_BASE64" | base64 -d > /app/jwt-keystore.jks
  export JWT_KEYSTORE_PATH="file:/app/jwt-keystore.jks"
fi

exec java -jar app.jar
