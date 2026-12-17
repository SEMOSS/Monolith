#!/bin/bash

# Exit on any error
set -e

echo "Starting build process..."

# Navigate up one folder and into Semoss
echo "Building Semoss..."
cd ../../Semoss
mvn clean install -U -DskipTests=true

# Navigate up one folder and into Monolith
echo "Building Monolith..."
cd ../Monolith
mvn clean install -U -DskipTests=true

echo "Staging Semoss js folder for the node execution environment..."
rm -rf target/docker-js
cp -R ../Semoss/js target/docker-js
rm -rf target/docker-js/node_env/node_modules

# Local folders built into the image in place of the base image's copies. Each one
# is used when the folder exists; comment a line out to keep the base image's copy.
LOCAL_PY=../Semoss/py
LOCAL_ARTIFACTS=../semoss-artifacts

echo "Staging the local py and semoss-artifacts folders..."
rm -rf target/docker-py target/docker-artifacts
mkdir -p target/docker-py target/docker-artifacts
if [ -n "${LOCAL_PY}" ] && [ -d "${LOCAL_PY}" ]; then
    echo "Using ${LOCAL_PY}"
    # the files the semosshome build takes from py (Semoss/semosshome.xml)
    tar -C "${LOCAL_PY}" --exclude='./testing' --exclude='./install_config/.venv' --exclude='__pycache__' \
        --exclude='.DS_Store' -cf - . | tar -C target/docker-py -xf -
else
    echo "Keeping the base image's py folder"
fi
if [ -n "${LOCAL_ARTIFACTS}" ] && [ -d "${LOCAL_ARTIFACTS}" ]; then
    echo "Using ${LOCAL_ARTIFACTS}"
    tar -C "${LOCAL_ARTIFACTS}" --exclude='./.git' --exclude='.DS_Store' -cf - . | tar -C target/docker-artifacts -xf -
else
    echo "Keeping the base image's semoss-artifacts"
fi

# Build Docker image from parent directory to access target folder
echo "Building Docker image..."
docker build --no-cache -f local-docker-testing/Dockerfile -t local-monolith .
echo "Build process completed successfully!"

cd local-docker-testing

echo "Optional: attempting to use trivy to scan image"
trivy image --severity HIGH,CRITICAL --scanners vuln --output results.txt local-monolith:latest
echo "Done scanning imgae, output file in results.txt"
