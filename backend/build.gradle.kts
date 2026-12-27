plugins {
    java
    id("org.springframework.boot") version "4.2.1"
    id("io.spring.dependency-management") version "1.1.7"
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
        vendor = JvmVendorSpec.ADOPTIUM
    }
}

repositories {
    mavenCentral()
}

// Jackson 3.1.9 취약점(CVE-2026-142547 등 3건) 때문에 덮어쓴다. Boot가 3.1.10 이상의 3.1.x 또는 3.3.1 이상을 고르면 지운다.
extra["jackson-bom.version"] = "3.1.10"

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-actuator")

    testImplementation("com.tngtech.archunit:archunit-junit6:1.5.1")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
}
