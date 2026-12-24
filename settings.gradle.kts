name: Build StockShop Plugin

on:
push:
branches: [ main, master ]
workflow_dispatch:

permissions:
contents: read

jobs:
build:
runs-on: ubuntu-latest

steps:
  - name: Check out repository
    uses: actions/checkout@v7

  - name: Set up Java 25
    uses: actions/setup-java@v6
    with:
      distribution: 'temurin'
      java-version: '25'

  - name: Set up Gradle
    uses: gradle/actions/setup-gradle@v6
    with:
      gradle-version: 'current'

  - name: Build Plugin JAR
    run: gradle build --no-daemon

  - name: Upload JAR artifact
    uses: actions/upload-artifact@v7
    with:
      path: build/libs/StockShop-2.0.0.jar
      archive: false
      if-no-files-found: error
