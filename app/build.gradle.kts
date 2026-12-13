plugins { id("com.android.application") }

val isolatedRuntimeCheck = providers.gradleProperty("lexiflow.isolatedRuntimeCheck").orNull == "true"
val researchProfile = providers.gradleProperty("lexiflow.research").orNull == "true"
val researchCheck = providers.gradleProperty("lexiflow.researchCheck").orNull == "true"
val researchDictionary = providers.gradleProperty("lexiflow.researchDictionary").orNull
val stage2Edition = providers.gradleProperty("lexiflow.stage2Edition").orNull
val guestApiOrigin = providers.gradleProperty("lexiflow.guestApiOrigin").getOrElse("unconfigured")
val guestUsbTrust = providers.gradleProperty("lexiflow.guestUsbTrust").orNull == "true"
require(!guestUsbTrust || (stage2Edition == "guest" && guestApiOrigin == "https://localhost:8443")) {
    "USB trust is only available to the Guest research build on https://localhost:8443"
}
val languageFixture = providers.gradleProperty("lexiflow.languageFixture").orNull == "true"
val metadataFixture = providers.gradleProperty("lexiflow.metadataFixture").orNull == "true"
val editorialApproval = providers.gradleProperty("lexiflow.editorial.approval").orNull
val expansionApproval = providers.gradleProperty("lexiflow.expansion.approval").orNull
val editorialExtensionKeys = listOf("review", "approval", "candidateSha256", "approvalSha256")
val editorialExtension = editorialExtensionKeys.filter {
    providers.gradleProperty("lexiflow.editorial.extension.$it").isPresent
}
val multilingualPin = providers.gradleProperty("lexiflow.multilingualManifestSha256").orNull
require(!metadataFixture || languageFixture) { "Metadata fixtures require isolated languagecheck" }
require(editorialApproval == null || (multilingualPin != null && !languageFixture)) {
    "Editorial admission requires a pinned research dictionary and a separate approval file"
}
require(expansionApproval == null || (multilingualPin != null && !languageFixture && editorialApproval == null)) {
    "Additive admission requires a pinned research dictionary and its own approval"
}
require(editorialExtension.isEmpty() || (editorialApproval != null && editorialExtension == editorialExtensionKeys)) {
    "Combined editorial admission requires the core approval and all four extension inputs"
}
require(!languageFixture || (researchProfile && researchCheck && multilingualPin != null)) {
    "Language fixtures require an explicit isolated researchcheck build and manifest pin"
}
require(multilingualPin == null || (researchProfile && researchDictionary != null
        && multilingualPin.matches(Regex("[0-9a-f]{64}")))) { "v4 requires a pinned research dictionary" }
require(stage2Edition == null || (researchProfile && !researchCheck && stage2Edition in setOf("demo", "guest"))) {
    "Stage 2 edition must be demo or guest and use a separate research build"
}
require(!researchProfile || !isolatedRuntimeCheck) { "Research and runtimecheck profiles are separate" }
require(researchProfile || (!researchCheck && researchDictionary == null)) {
    "Research options require an explicit research profile"
}
val releaseDictionary = providers.gradleProperty("lexiflow.releaseDictionary").orNull
val releaseDictionaryHash = providers.gradleProperty("lexiflow.approvedManifestSha256").orNull
require((releaseDictionary == null) == (releaseDictionaryHash == null)) {
    "Pass both lexiflow.releaseDictionary and lexiflow.approvedManifestSha256"
}
require(releaseDictionaryHash == null || releaseDictionaryHash.matches(Regex("[0-9a-f]{64}"))) {
    "lexiflow.approvedManifestSha256 must be a lowercase SHA-256"
}
val generatedReleaseAssets = layout.buildDirectory.dir("generated/approved-dictionary/${releaseDictionaryHash ?: "unused"}")
if (releaseDictionary != null) {
    val source = rootProject.file(releaseDictionary)
    val pipeline = rootProject.file("research/prototypes/sqlite_poc")
    val prepareDictionary = tasks.register<Exec>("prepareApprovedDictionary") {
        inputs.files(source.resolve("manifest.json"), source.resolve("dictionary.sqlite"))
        inputs.files(rootProject.fileTree(pipeline) { include("*.py", "schema.sql") })
        inputs.property("approvedManifestSha256", releaseDictionaryHash!!)
        outputs.dir(generatedReleaseAssets)
        commandLine(providers.gradleProperty("lexiflow.python").getOrElse("python"),
            pipeline.resolve("prepare_release_asset.py"), source, generatedReleaseAssets.get().asFile,
            releaseDictionaryHash)
    }
    tasks.configureEach {
        if (name == "mergeReleaseAssets") dependsOn(prepareDictionary)
    }
}
if (isolatedRuntimeCheck) {
    layout.buildDirectory.set(rootProject.layout.projectDirectory.dir(".gradle/runtimecheck-build/app"))
} else if (researchProfile) {
    val output = when {
        metadataFixture -> "stage2-editorial-languagecheck-build"
        languageFixture -> "stage2-p3c2-languagecheck-build"
        guestUsbTrust -> "stage2-guest-usb-build"
        multilingualPin != null -> "stage2-${stage2Edition ?: "research"}-multilingual-build"
        else -> when (stage2Edition) {
            "demo", "guest" -> "stage2-$stage2Edition-build"
            else -> if (researchCheck) "researchcheck-build" else "research-build"
        }
    }
    val buildOutput = if (expansionApproval == null) output else "additive-$output"
    layout.buildDirectory.set(rootProject.layout.projectDirectory.dir(".gradle/$buildOutput/app"))
}

android {
    namespace = "app.lexiflow"
    if (multilingualPin != null) buildFeatures.resValues = true
    compileSdk { version = release(37) }
    defaultConfig {
        applicationId = "app.lexiflow"
        minSdk = 29
        targetSdk = 37
        versionCode = 1
        versionName = "0.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        javaCompileOptions {
            annotationProcessorOptions {
                argument("room.schemaLocation", project.file("schemas").path)
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    if (isolatedRuntimeCheck) {
        buildTypes.getByName("debug").applicationIdSuffix = ".runtimecheck"
    }
    val debug = sourceSets.getByName("debug")
    if (stage2Edition == "guest") {
        debug.manifest.srcFile("src/stage2Guest/AndroidManifest.xml")
        val bot = providers.gradleProperty("lexiflow.guestBotUsername").getOrElse("unconfigured")
        val trust = if (guestUsbTrust) {
            val resources = rootProject.file(".gradle/rc-live/res")
            require(resources.resolve("raw/guest_usb_ca.pem").isFile) { "Prepare the local Guest USB CA first" }
            debug.res.srcDirs(resources, "src/stage2GuestUsb/res")
            "@xml/guest_usb_tls"
        } else "@null"
        buildTypes.getByName("debug").manifestPlaceholders.putAll(mapOf(
            "guestApiOrigin" to guestApiOrigin, "guestBotUsername" to bot, "guestNetworkSecurityConfig" to trust
        ))
    }
    if (researchProfile) {
        val suffix = if (languageFixture) ".languagecheck" else when (stage2Edition) {
            "demo" -> ".stage2demo"
            "guest" -> ".stage2guest"
            else -> if (researchCheck) ".researchcheck" else ".research"
        }
        buildTypes.getByName("debug").applicationIdSuffix = suffix
        if (multilingualPin != null) buildTypes.getByName("debug").resValue("string","v4_dictionary_manifest_pin",multilingualPin)
        debug.res.srcDir(when (stage2Edition) {
            "demo" -> "src/stage2Demo/res"
            "guest" -> "src/stage2Guest/res"
            else -> "src/researchProfile/res"
        })
        val expectedPair = setOf("manifest.json", "dictionary.sqlite")
        val dictionary = rootProject.file(researchDictionary
            ?: "research/data/processed/research-app/dictionary-research")
        val processed = rootProject.file("research/data/processed").canonicalFile.toPath()
        require(dictionary.canonicalFile.toPath().startsWith(processed)
                && dictionary.list()?.toSet() == expectedPair
                && expectedPair.all { dictionary.resolve(it).isFile }) {
            "Select an exact research dictionary pair under research/data/processed"
        }
        val assets = layout.buildDirectory.dir("generated/research-dictionary-assets")
        debug.assets.srcDir(assets.get().asFile)
        val stageResearch = tasks.register<Sync>("stageResearchDictionary") {
            into(assets)
            from(dictionary) {
                include(expectedPair)
                into("dictionary-research")
            }
        }
        val python = providers.gradleProperty("lexiflow.python").getOrElse("python")
        val pipeline = rootProject.file("research/prototypes/sqlite_poc")
        val multilingualInputs = if (multilingualPin == null || editorialApproval != null || expansionApproval != null) emptyList() else {
            val required = if (languageFixture) listOf("baseline") else
                listOf("baseline","staging","archives","plan")
            required.flatMap { name ->
                val value = providers.gradleProperty("lexiflow.multilingual." + name).orNull
                    ?: error("Missing lexiflow.multilingual.$name")
                listOf("--$name",rootProject.file(value).path)
            }
        }
        val verifyResearch = tasks.register<Exec>("verifyResearchDictionary") {
            if (multilingualPin == null) {
                commandLine(python,pipeline.resolve("research_package.py"),"validate",dictionary)
            } else if (expansionApproval != null) {
                dependsOn(stageResearch)
                fun expansionInput(name: String): String =
                    providers.gradleProperty("lexiflow.expansion.$name").orNull ?: error("Missing lexiflow.expansion.$name")
                commandLine(python,rootProject.file("scripts/admit-stage2-expansion.py"),"validate",
                    "--baseline",rootProject.file(expansionInput("baseline")),
                    "--proposal",rootProject.file(expansionInput("proposal")),
                    "--approval",rootProject.file(expansionApproval),
                    "--staging",rootProject.file(expansionInput("staging")),
                    "--archives",rootProject.file(expansionInput("archives")),
                    "--proposal-sha256",expansionInput("proposalSha256"),
                    "--approval-sha256",expansionInput("approvalSha256"),
                    "--manifest-sha256",multilingualPin,
                    "--output",assets.get().dir("dictionary-research").asFile)
            } else if (editorialApproval != null) {
                dependsOn(stageResearch)
                fun editorialInput(name: String): String =
                    providers.gradleProperty("lexiflow.editorial.$name").orNull ?: error("Missing lexiflow.editorial.$name")
                commandLine(python,rootProject.file("scripts/admit-stage2-editorial.py"),"validate",
                    rootProject.file(editorialInput("baseline")),rootProject.file(editorialInput("review")),
                    rootProject.file(editorialApproval),assets.get().dir("dictionary-research").asFile,
                    "--candidate-sha256",editorialInput("candidateSha256"),
                    "--approval-sha256",editorialInput("approvalSha256"),"--manifest-sha256",multilingualPin)
                if (editorialExtension.isNotEmpty()) {
                    args("--extension-review",rootProject.file(editorialInput("extension.review")),
                        "--extension-approval",rootProject.file(editorialInput("extension.approval")),
                        "--extension-candidate-sha256",editorialInput("extension.candidateSha256"),
                        "--extension-approval-sha256",editorialInput("extension.approvalSha256"))
                }
            } else {
                dependsOn(stageResearch)
                commandLine(listOf(python,pipeline.resolve("research_multilingual.py"),"validate",
                    "--output",assets.get().dir("dictionary-research").asFile,"--digest",multilingualPin)
                    + multilingualInputs + (if (languageFixture) listOf("--fixture") else emptyList())
                    + (if (metadataFixture) listOf("--metadata-fixture") else emptyList()))
            }
        }
        if (multilingualPin == null) stageResearch.configure { dependsOn(verifyResearch) }
        tasks.configureEach {
            if (name == "mergeDebugAssets" || (name.contains("Debug", ignoreCase = true) && name.contains("Lint", ignoreCase = true))) {
                dependsOn(stageResearch,verifyResearch)
            }
        }
    } else {
        debug.assets.srcDir(rootProject.file("research/data/processed/android-debug-assets"))
    }
    if (isolatedRuntimeCheck && providers.gradleProperty("lexiflow.designPreview").orNull == "true") {
        sourceSets.getByName("debug").assets.srcDir(rootProject.file("research/data/processed/design-preview"))
    }
    sourceSets.getByName("androidTest").assets.srcDir(rootProject.file("research/data/processed/android-test-assets"))
    sourceSets.getByName("androidTest").assets.srcDir("schemas")
    if (isolatedRuntimeCheck && providers.gradleProperty("lexiflow.capacityFixture").orNull == "true") {
        sourceSets.getByName("androidTest").assets.srcDir(rootProject.file(".gradle/benchmark-capacity-assets"))
    }
    if (releaseDictionary != null) {
        sourceSets.getByName("release").assets.srcDir(generatedReleaseAssets.get().asFile)
    }
}
dependencies {
    implementation("androidx.activity:activity-ktx:1.13.0")
    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.2")
    implementation("com.google.android.material:material:1.14.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-savedstate:2.6.2")
    implementation("androidx.room:room-runtime:2.6.1")
    annotationProcessor("androidx.room:room-compiler:2.6.1")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
}
