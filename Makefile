GRADLE := ./gradlew --quiet
VERSION ?= 0.1.0

default: help

#==========================================================================================
##@ Testing
#==========================================================================================
.PHONY: test
test: ## run the unit tests (app + libs)
	@$(GRADLE) :app:testDebugUnitTest :libs:opensubsonic:test
	@echo "✅ tests passed"

.PHONY: lint
lint: ## run detekt (detekt.yml) and Android lint; any warning fails
	@$(GRADLE) detekt :app:lintDebug
	@echo "✅ lint passed"

COVERAGE_THRESHOLD ?= 70
.PHONY: coverage
coverage: ## check the line coverage of every package outside ui
	@report=$$($(GRADLE) koverLogChecked) || { echo "$$report"; exit 1; }; \
	echo "$$report" | awk -v min="$(COVERAGE_THRESHOLD)" ' \
		/^io\.[a-z.]*: [0-9.]+%$$/ { \
			n++; pct = $$2 + 0; pkg = substr($$1, 1, length($$1) - 1); \
			if (pct < min) { printf "❌ %s: %.1f%% (below %s%%)\n", pkg, pct, min; fail = 1 } \
			else printf "✅ %s: %.1f%%\n", pkg, pct \
		} \
		END { \
			if (!n) { print "❌ no coverage data"; exit 1 } \
			if (fail) { printf "❌ coverage below threshold (%s%%)\n", min; exit 1 } \
			printf "✅ coverage: all packages >= %s%%\n", min \
		}'

.PHONY: license-check
license-check: ## check the licenses of everything the app ships (allowedLicenses.json)
	@$(GRADLE) :app:licenseeAndroidRelease
	@echo "✅ licenses allowed"

CHECKS := test license-check lint coverage

.PHONY: verify
verify: ## run all checks; runs every check and fails if any fail
	@fail=0; \
	for target in $(CHECKS); do \
		echo "==================== make $$target ===================="; \
		$(MAKE) --no-print-directory $$target || fail=1; \
	done; \
	if [ $$fail -ne 0 ]; then \
		echo "❌ verify failed (see above)"; \
		exit 1; \
	fi; \
	echo "✅ verify passed"

.PHONY: coverage-report
coverage-report: ## write a browsable coverage report
	@$(GRADLE) koverHtmlReportChecked
	@echo "build/reports/kover/htmlChecked/index.html"

#==========================================================================================
##@ Running
#==========================================================================================
ADB ?= $(or $(shell command -v adb),$(ANDROID_HOME)/platform-tools/adb,adb)
.PHONY: run
run: ## build the debug app, install it on the connected device or emulator, and open it
	@$(GRADLE) :app:installDebug
	@$(ADB) shell am start -n io.github.aethermusic.android.debug/io.github.aethermusic.android.MainActivity

#==========================================================================================
##@ Building
#==========================================================================================
APK_DIR := build/apk

.PHONY: apk
apk: ## build the minified APK into build/apk: make apk VERSION=1.2.3 (signed when AETHER_KEYSTORE is set)
	@rm -rf $(APK_DIR) app/build/outputs/apk/release
	@$(GRADLE) :app:assembleRelease -PappVersion="$(VERSION)"
	@mkdir -p $(APK_DIR)
	@if [ -f app/build/outputs/apk/release/app-release.apk ]; then \
		cp app/build/outputs/apk/release/app-release.apk "$(APK_DIR)/aether_$(VERSION)_android.apk"; \
	else \
		cp app/build/outputs/apk/release/app-release-unsigned.apk "$(APK_DIR)/aether_$(VERSION)_android_unsigned.apk"; \
	fi
	@ls $(APK_DIR)/*.apk

.PHONY: build
build: ## use goreleaser to build the release files into dist, without publishing
	@goreleaser release --snapshot --clean
	@cp $(APK_DIR)/*.apk dist/

WEBUI_DIR ?= ../aether-server/webui
.PHONY: icons
icons: ## regenerate the icons from the web UI's Material Symbols (WEBUI_DIR=../aether-server/webui, after npm install there)
	@python3 tools/generate-icons.py "$(WEBUI_DIR)"

#==========================================================================================
##@ Release
#==========================================================================================

.PHONY: check-branch
check-branch:
	@current_branch=$$(git symbolic-ref --short HEAD) && \
	if [ "$$current_branch" != "main" ]; then \
		echo "Error: You are on branch '$$current_branch'. Please switch to 'main'."; \
		exit 1; \
	fi

.PHONY: check-git-clean
check-git-clean: # check if git repo is clean
	@git diff --quiet

.PHONY: tag
tag: check-git-clean check-branch ## create a git tag to publish a new release
	@[ "${version}" ] || ( echo ">> version is not set, usage: make tag version=\"v1.2.3\" "; exit 1 )
	@echo "$(version)" | grep -Eq '^v[0-9]+\.[0-9]+\.[0-9]+(-[0-9A-Za-z.-]+)?$$' || ( echo ">> version \"$(version)\" must look like v1.2.3 (leading v): release.yml only publishes v*.*.* tags"; exit 1 )
	@git tag -d $(version) || true
	@git tag -a $(version) -m "Release version: $(version)"
	@git push --delete origin $(version) || true
	@git push origin $(version) || true

.PHONY: clean
clean: ## clean build env
	@$(GRADLE) clean
	@rm -rf dist

#==========================================================================================
#  Help
#==========================================================================================
.PHONY: help
help: # Display this help.
	@awk 'BEGIN {FS = ":.*##"; printf "\nUsage:\n  make \033[36m<target>\033[0m\n"} /^[a-zA-Z_0-9-]+:.*?##/ { printf "  \033[36m%-15s\033[0m %s\n", $$1, $$2 } /^##@/ { printf "\n\033[1m%s\033[0m\n", substr($$0, 5) } ' $(MAKEFILE_LIST)
