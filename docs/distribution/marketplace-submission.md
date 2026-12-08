# DataCube AU Android submission packet

English listing copy and channel evidence, reviewed December 7, 2026. The signed release, publisher declarations and marketplace approvals are outstanding.

## Listing fields

| Field | Value |
| --- | --- |
| App name | DataCube AU |
| Category | Education. Select the closest education or learning category offered by each portal. |
| Package | `au.datacube.app` |
| Operator | Zahed Investment Ltd, as identified in the application's terms. The authorized publisher supplies its verified legal identity and software rights documentation. |
| Official website | https://datacube.fabianodev.xyz |
| Privacy policy | https://datacube.fabianodev.xyz/policy#privacy |
| Terms | https://datacube.fabianodev.xyz/policy#terms |
| Support | In the Android app, open Settings → Community for help and updates. The website's support email uses `NEXT_PUBLIC_SUPPORT_EMAIL`. The publisher must supply and verify a monitored private contact for account, privacy and store inquiries. |
| Compatibility | Android 8.0 or newer, 64-bit ARM. The candidates target Android 15 (API 35). On-device AI requires a compatible installed model and sufficient memory and storage. A microphone is optional. |
| Language of these materials | English |

### Short description

Turn study documents into notes, practice questions and podcasts.

### Full description

Open your study material in DataCube AU and ask questions about what you have read. Organize documents into collections, use Smart Note to prepare a revision outline, and turn a topic into practice questions. Prediction suggests areas to revisit. You can also explore a diagram, record a voice note or listen to a study podcast based on your material.

Sign in and choose a model that fits your phone. Supported models process study material on the device. Sign-in and model downloads require an internet connection. Once a suitable model is installed, you can return to your saved documents for offline study. Available AI and audio features depend on the model and device. Check generated answers against your source material.

### Release notes

Study and podcast notifications now open the corresponding document tool. Voice-note playback recovers when Android stops reporting progress. Study note headings and chart labels are easier to distinguish in documents with closely spaced values.

## Assets

The [listing icon](datacube-au-icon-512.png) is a 512 × 512 PNG, 158,556 bytes. Its SHA-256 is `f8588cefb9f76488c1214b8d30f49bf46041b71d9416b2f4a5a92a5a4645c6bf`.

The Native Android emulator test captures three screens. It renders the actual Home, Documents and document workspace screens with a sample text about the water cycle. After a successful run the CI diagnostic artifact contains `diagnostics/marketplace/home.jpg`, `documents.jpg` and `workspace.jpg` with the checkout SHA and file checksums. The collector checks JPEG format, 1080 × 1920 dimensions, distinct image hashes and a size below 1,000,000 bytes per image. Use the successful release-source captures after visually checking them against the signed build. These captures exercise the UI with a local fixture and provide no physical-device or model accuracy evidence.

## Release artifacts

Both review APKs were built by the same job from GitHub's PR merge checkout `bdcd52de025023055ab0761c3914fb07b2754746`, for PR #163 head `7036ec9ca53928b536af0d09fdbf47a5a30d0746`. They carry version 1.0.2192 (2192). The table gives the SHA-256 of the APK inside each CI archive. [Paired review manifest](https://github.com/DATACUBEAU/Datacube_Au/actions/runs/47796822077/artifacts/16050198002)

| Destination | Build and update path | APK bytes | Unsigned review APK SHA-256 |
| --- | --- | ---: | --- |
| OPPO App Market | Store build, updates through the market | 87,295,018 | `0b5ea159650bb24c9067484399703c33aa9bb6bd2478e88ce5305b3ae03b7080` |
| Uptodown and official website | One identical direct build with user-initiated Android updates | 87,295,178 | `b7632905c9f4cfd30f9982d80075f4ddd1d6b23c13a960f80640b435ffe94cb3` |

Signing changes the file hash. Before any upload, record the final signed APK hash, package version, original certificate SHA-256, security-warning disposition and same-signer device upgrade result for each edition. Use the same approved direct file on Uptodown and the website. [OPPO review archive](https://github.com/DATACUBEAU/Datacube_Au/actions/runs/47796822077/artifacts/16048389605) · [Direct review archive](https://github.com/DATACUBEAU/Datacube_Au/actions/runs/47796822077/artifacts/16048549398)

## Permission and advertising disclosures

| Merged permission | Disclosed purpose |
| --- | --- |
| INTERNET, ACCESS_NETWORK_STATE | Account services, connectivity checks and user-requested model downloads. The direct edition also checks for app updates. |
| RECORD_AUDIO | Record voice input when the user selects it and grants microphone access. |
| POST_NOTIFICATIONS | Optional notifications for background tasks and study activities. |
| FOREGROUND_SERVICE, FOREGROUND_SERVICE_DATA_SYNC, FOREGROUND_SERVICE_SPECIAL_USE | Keep user-started background work, local inference and audio preparation or playback running. |
| WAKE_LOCK, RECEIVE_BOOT_COMPLETED | WorkManager can run and reschedule pending background jobs. |
| au.datacube.app.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION | App-scoped protection for dynamically registered receivers. |
| REQUEST_INSTALL_PACKAGES | Direct edition only, for a user-approved app update. The OPPO APK omits the installer permission and the direct-update file provider. |

For the currently reviewed APKs, commercial advertising is disabled and the runtime excludes both proposed advertising SDKs. Core study is available without watching ads. The Android privacy policy covers accounts, local study data, optional compatibility reporting and retention. No private study content is used for advertising targeting. For a future ad-enabled build, update the store disclosures and privacy notice to match the selected SDK's actual data collection, data recipients, purposes, consent controls, age suitability and deletion process before serving. [DataCube AU privacy policy](https://datacube.fabianodev.xyz/policy#privacy) · [Start.io publisher privacy guidance](https://support.start.io/hc/en-us/articles/360006466034-Start-io-s-Publisher-Guidelines-for-GDPR)

## Marketplace and provider decisions

**OPPO.** The global publishing guide calls for a registered developer, APK, category, countries, localized information, copyright certification and a content rating. English is the default. It specifies a matching 512 × 512 PNG under 1 MB and three to five 1080 × 1920 JPG or PNG screenshots of up to 1 MB each. Complete rights and age declarations for the selected territories in the publisher account. [Publishing guide](https://developers.oppomobile.com/wiki/doc/index#id=8) · [Updates](https://developers.oppomobile.com/wiki/doc/index#id=9)

**OPPO and AdMob.** Google lists OPPO App Market as a supported store. Full serving requires a verified publisher and a published listing linked to the exact package, followed by AdMob readiness review. OPPO requires appropriate, user-closeable placements and prohibits “task completion ads” in its Ads section, clause 2.14. Withhold the watch-to-unlock offer on OPPO unless the marketplace explicitly approves this design. A supported store does not establish approval of an app or placement. [OPPO review guidelines](https://developers.oppomobile.com/wiki/doc/index#id=16) · [AdMob supported stores](https://support.google.com/admob/answer/9989980) · [AdMob app readiness](https://support.google.com/admob/answer/10564477)

**Uptodown.** An authorized rights holder uses the Developers Console to provide the APK, package, category, official website, author, nationality, applicable age rating, countries, version, licensing and actual monetization model. The English short description limit is 70 characters and the full description must have at least 50 words. Editorial review covers functionality, accurate descriptive material, security and intrusive advertising. Supply publisher-confirmed licensing and entitlement declarations. The site's publishing documentation separately describes the optional Uptodown Ads service. [Submission fields](https://support.uptodown.com/hc/en-us/articles/360053260491-How-to-publish-an-app-on-Uptodown) · [Publication criteria](https://support.uptodown.com/hc/en-us/articles/360052792972-Uptodown-s-app-publication-criteria)

**Direct edition and Start.io.** Start.io documents registration with a third-party Android store URL and adding the URL after an unpublished app goes live. The reviewed documentation gives no app-specific approval for DataCube AU, nor an explicit standalone website-install entitlement. Obtain publisher approval and confirmation that the Uptodown listing and website-origin installs of this package are eligible. Keep commercial serving disabled for any unconfirmed source. Provide the reviewed store listing and developer website for the provider's app-ads.txt procedure once authorized. [Adding a new app](https://support.start.io/hc/en-us/articles/202766743-Adding-a-New-App) · [App-ads.txt](https://support.start.io/hc/en-us/articles/360007601619-How-to-Add-App-ads-txt-to-Your-Website)
