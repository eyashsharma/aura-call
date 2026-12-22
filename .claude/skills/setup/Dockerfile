FROM ubuntu:24.04
RUN apt-get update && apt-get install -y --no-install-recommends \
    openjdk-21-jdk-headless aapt dalvik-exchange zipalign apksigner curl ca-certificates unzip git \
 && rm -rf /var/lib/apt/lists/*
