plugins {
    `kotlin-dsl`
}

group = "com.simtop.foundation"
version = "1.1.0"

dependencies {
    implementation("org.webjars.npm:cytoscape:3.35.0")
    testImplementation(gradleTestKit())
    testImplementation("org.junit.jupiter:junit-jupiter-api:6.1.3")
    testRuntimeOnly("org.junit.jupiter:junit-jupiter-engine:6.1.3")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:6.1.3")
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}
