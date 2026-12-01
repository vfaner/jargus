#!/usr/bin/env bash
# 构建 百目 JArgus Docker 镜像
# 用法：./scripts/docker-build.sh [版本号]；不给版本号时读取 pom.xml，避免默认值随发版漂移
set -euo pipefail

IMAGE_NAME="jargus"

cd "$(dirname "$0")/.."

POM_VERSION="$(python3 -c 'import xml.etree.ElementTree as E; r = E.parse("pom.xml").getroot(); print(r.findtext("{http://maven.apache.org/POM/4.0.0}version") or "")' 2>/dev/null || true)"
IMAGE_TAG="${1:-${POM_VERSION:-latest}}"

echo ">>> 构建镜像 ${IMAGE_NAME}:${IMAGE_TAG} ..."
docker build -t "${IMAGE_NAME}:${IMAGE_TAG}" -t "${IMAGE_NAME}:latest" .

echo ">>> 构建完成："
docker images "${IMAGE_NAME}" --format "table {{.Repository}}\t{{.Tag}}\t{{.Size}}\t{{.CreatedAt}}"
