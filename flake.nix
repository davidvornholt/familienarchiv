{
  description = "Familienarchiv, a photo and film archive app for Google TV";

  inputs.nixpkgs.url = "github:NixOS/nixpkgs/nixos-unstable";

  outputs =
    { nixpkgs, ... }:
    let
      system = "x86_64-linux";
      pkgs = import nixpkgs {
        inherit system;
        config = {
          allowUnfree = true;
          android_sdk.accept_license = true;
        };
      };
      buildToolsVersion = "37.0.0";
      sdkFor =
        extra:
        (pkgs.androidenv.composeAndroidPackages (
          {
            buildToolsVersions = [ buildToolsVersion ];
            includeCmake = false;
            includeNDK = false;
          }
          // extra
        )).androidsdk;
      buildSdk = sdkFor { platformVersions = [ "37.0" ]; };
      # Android TV 12 (API 31), for trying the app in an emulator.
      tvSdk = sdkFor {
        platformVersions = [ "31" ];
        includeEmulator = true;
        includeSystemImages = true;
        systemImageTypes = [ "android-tv" ];
        abiVersions = [ "x86" ];
      };
      jdk = pkgs.jdk21_headless;
      sdkHome = "${buildSdk}/libexec/android-sdk";
    in
    {
      packages.${system}.tv-sdk = tvSdk;
      devShells.${system}.default = pkgs.mkShell {
        packages = [
          buildSdk
          jdk
          pkgs.exiftool
          pkgs.ffmpeg
          pkgs.just
          pkgs.poppler-utils
          (pkgs.python3.withPackages (p: [
            p.pillow
            p.brotli
            p.fonttools
            p.numpy
            p.opencv4
            p.pyshp
          ]))
        ];
        ANDROID_HOME = sdkHome;
        ANDROID_SDK_ROOT = sdkHome;
        JAVA_HOME = jdk.home;
        # AGP otherwise downloads an aapt2 that runs on NixOS only through nix-ld.
        GRADLE_OPTS = "-Dorg.gradle.project.android.aapt2FromMavenOverride=${sdkHome}/build-tools/${buildToolsVersion}/aapt2";
      };
    };
}
