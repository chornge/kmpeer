UNAME_M := $(shell uname -m)

# Simulators only run slices of the host's architecture.
ifneq (,$(filter arm64 aarch64,$(UNAME_M)))
    KN_TEST_TARGET     := watchosSimulatorArm64
    KN_IOS_TEST_TARGET := iosSimulatorArm64
    WATCH_SIM_ARCH     := arm64
else
    KN_TEST_TARGET     := watchosX64
    KN_IOS_TEST_TARGET := iosX64
    WATCH_SIM_ARCH     := x86_64
endif

ANDROID_SDK ?= $(if $(ANDROID_HOME),$(ANDROID_HOME),$(HOME)/Library/Android/sdk)
ADB         := $(ANDROID_SDK)/platform-tools/adb
EMULATOR    := $(ANDROID_SDK)/emulator/emulator
AVDMANAGER  := $(ANDROID_SDK)/cmdline-tools/latest/bin/avdmanager
SDKMANAGER  := $(ANDROID_SDK)/cmdline-tools/latest/bin/sdkmanager

# Emulators run system images of the host's architecture.
ANDROID_ABI := $(if $(filter arm64 aarch64,$(UNAME_M)),arm64-v8a,x86_64)

AVD_NAME    ?= Kmpeer_Wear
WEAR_IMAGE  ?= system-images;android-34;android-wear;$(ANDROID_ABI)
WEAR_DEVICE ?= wearos_large_round

# A phone to pair with the Wear AVD. Pairing needs the Pixel Watch app, which only the Play
# Store provides, so the image must be a Play one.
PHONE_AVD_NAME ?= Kmpeer_Phone
PHONE_IMAGE    ?= system-images;android-34;google_apis_playstore;$(ANDROID_ABI)
PHONE_DEVICE   ?= pixel_6

# Pinned to the host arch: the pre-build script stages one Kotlin slice, chosen from ARCHS.
WATCH_SIM_FLAGS := ARCHS=$(WATCH_SIM_ARCH) ONLY_ACTIVE_ARCH=YES

SAMPLE_DIR := kmpeer/sample/apple
SAMPLE_APP := $(SAMPLE_DIR)/build/DerivedData/Build/Products/Debug-iphonesimulator/KmpeerSamplePhone.app

.DEFAULT_GOAL := help

.PHONY: help test test-device lint api-check api-dump docs publish-local \
	wear-avd wear-emulator android-avd android-emulator wear-pair \
	sample-android sample-wear-check sample-apple sample-check clean

help:
	@echo "kmpeer"
	@echo ""
	@echo "  Library"
	@echo "    test               Tests on this host's iOS and watchOS simulators and the JVM"
	@echo "    test-device        Android device tests on a running watch emulator or device"
	@echo "    lint               detekt over the library and the samples"
	@echo "    api-check          Fail if the public API changed without an updated dump"
	@echo "    api-dump           Accept the public API as it is now"
	@echo "    docs               API reference into kmpeer/build/dokka/html"
	@echo "    publish-local      Every target into ~/.m2, unsigned, to try in another build"
	@echo ""
	@echo "  Emulators"
	@echo "    wear-avd           Create the Wear OS emulator"
	@echo "    wear-emulator      Start it"
	@echo "    android-avd        Create a Play Store phone emulator to pair with it"
	@echo "    android-emulator   Start it"
	@echo "    wear-pair          Pair the running phone and watch emulators"
	@echo ""
	@echo "  Sample (the README demo as four real apps)"
	@echo "    sample-android     Assemble the phone and Wear OS samples"
	@echo "    sample-wear-check  Both directions between paired emulators (run wear-pair first)"
	@echo "    sample-apple       Build the iPhone sample, watch app included"
	@echo "    sample-check       Both directions between a new pair of simulators"
	@echo ""
	@echo "    clean              Delete Gradle output and the generated Xcode project"

test:
	./gradlew :kmpeer:$(KN_TEST_TARGET)Test :kmpeer:$(KN_IOS_TEST_TARGET)Test :kmpeer:testAndroidHostTest \
	  :kmpeer:sample:shared:testAndroidHostTest

# Needs Google Play services, so a Wear or Play image rather than a plain one.
test-device:
	./gradlew :kmpeer:connectedAndroidDeviceTest

lint:
	./gradlew detekt

api-check:
	./gradlew :kmpeer:checkKotlinAbi

api-dump:
	./gradlew :kmpeer:updateKotlinAbi

docs:
	./gradlew :kmpeer:dokkaGenerateHtml

publish-local:
	./gradlew :kmpeer:publishToMavenLocal

# `echo no` declines avdmanager's custom hardware profile prompt.
wear-avd:
	$(SDKMANAGER) "$(WEAR_IMAGE)"
	echo no | $(AVDMANAGER) create avd --force -n "$(AVD_NAME)" -k "$(WEAR_IMAGE)" -d $(WEAR_DEVICE)

wear-emulator:
	$(EMULATOR) -avd $(AVD_NAME) -no-audio

# avdmanager leaves the Play Store off even on a Play image.
android-avd:
	$(SDKMANAGER) "$(PHONE_IMAGE)"
	echo no | $(AVDMANAGER) create avd --force -n "$(PHONE_AVD_NAME)" -k "$(PHONE_IMAGE)" -d $(PHONE_DEVICE)
	perl -pi -e 's/^PlayStore\.enabled=.*/PlayStore.enabled=true/' "$(HOME)/.android/avd/$(PHONE_AVD_NAME).avd/config.ini"

android-emulator:
	$(EMULATOR) -avd $(PHONE_AVD_NAME) -no-audio

# The first pairing needs the Pixel Watch app on the phone and its prompts answered there.
wear-pair:
	ADB=$(ADB) kmpeer/sample/scripts/wear-pair.sh

sample-android:
	./gradlew :kmpeer:sample:android:assembleDebug :kmpeer:sample:wear:assembleDebug

sample-wear-check: sample-android
	ADB=$(ADB) kmpeer/sample/scripts/android-pair-check.sh \
	  kmpeer/sample/android/build/outputs/apk/debug/android-debug.apk \
	  kmpeer/sample/wear/build/outputs/apk/debug/wear-debug.apk

sample-apple:
	cd $(SAMPLE_DIR) && xcodegen generate --quiet
	cd $(SAMPLE_DIR) && xcodebuild -project KmpeerSample.xcodeproj -scheme KmpeerSamplePhone \
	  -derivedDataPath build/DerivedData -destination 'generic/platform=iOS Simulator' \
	  $(WATCH_SIM_FLAGS) CODE_SIGN_IDENTITY=- CODE_SIGNING_REQUIRED=NO build

sample-check: sample-apple
	kmpeer/sample/scripts/apple-pair-check.sh "$(SAMPLE_APP)"

clean:
	./gradlew clean
	rm -rf $(SAMPLE_DIR)/KmpeerSample.xcodeproj $(SAMPLE_DIR)/build
