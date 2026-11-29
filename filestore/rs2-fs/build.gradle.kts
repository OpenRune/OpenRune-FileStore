dependencies {
    implementation(project(":definition"))
    implementation(project(":definition:rs2"))
    // Rs2StoreCache serves an openrs2 cache through the filesystem module's Cache
    api(project(":filesystem"))
    implementation("org.openrs2:openrs2-cache:0.1.0")
    implementation("org.openrs2:openrs2-cache-550:0.1.0")
    implementation("com.google.code.gson:gson:2.10.1")

    testImplementation("org.junit.jupiter:junit-jupiter-api:5.7.0")
    testImplementation("org.junit.jupiter:junit-jupiter-engine:5.7.0")
    testRuntimeOnly("org.junit.jupiter:junit-jupiter-engine:5.7.0")
}

tasks.register<JavaExec>("collectRs2GroupIronData") {
    group = "rs2"
    description = "Dumps RS3 quest and achievement data from the latest openrs2 build as JSON. Optional: -Pout=<dir>"
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("dev.openrune.rs2.tasks.CollectRs2GroupIronData")
    val out = (project.findProperty("out") as String?) ?: layout.buildDirectory.dir("rs2-data").get().asFile.path
    args("--out", out)
}

tasks.test {
    useJUnitPlatform()
    // Opt in to Rs2AllBuildsSpriteScanTest with `-Dscan=true`; it is skipped otherwise.
    System.getProperty("scan")?.let { systemProperty("scan", it) }
    // Opt in to Rs2ManifestScanTest with `-Dmanifestscan=true`; it is skipped otherwise.
    System.getProperty("manifestscan")?.let { systemProperty("manifestscan", it) }
    // Opt in to Rs2QuickChatScanTest with `-Dqcscan=true`; it is skipped otherwise.
    System.getProperty("qcscan")?.let { systemProperty("qcscan", it) }
    // Opt in to Rs2MapSceneIconScanTest with `-Dmsiscan=true`; it is skipped otherwise.
    System.getProperty("msiscan")?.let { systemProperty("msiscan", it) }
    // Opt in to Rs2MapElementScanTest with `-Dmelscan=true`; it is skipped otherwise.
    System.getProperty("melscan")?.let { systemProperty("melscan", it) }
    // Opt in to Rs2LiveCacheCodecTest with `-Dlivecache=true`; it is skipped otherwise.
    System.getProperty("livecache")?.let { systemProperty("livecache", it) }
    // Opt in to Rs2RoundTripDiffProbe with `-Ddiffprobe=true`; it is skipped otherwise.
    System.getProperty("diffprobe")?.let { systemProperty("diffprobe", it) }
    System.getProperty("questscan")?.let { systemProperty("questscan", it) }
    System.getProperty("achscan")?.let { systemProperty("achscan", it) }
    // Rs2AllBuildsSpriteScanTest prints per-build progress as it runs - stream it live
    // instead of buffering everything until the (long-running) test method finishes.
    testLogging {
        showStandardStreams = true
    }
}
