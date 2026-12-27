plugins {
    java
    id("org.springframework.boot") version "4.1.4"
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
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.mybatis.spring.boot:mybatis-spring-boot-starter:4.1.0")
    // MyBatis 3.5.19에 합쳐진 OGNL 3.4.4의 취약점(CVE-2026-113730) 때문에 올린다. 스타터가 3.5.20 이상을 가져오면 지운다.
    implementation("org.mybatis:mybatis:3.5.20")
    runtimeOnly("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")

    testImplementation("com.tngtech.archunit:archunit-junit6:1.5.1")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
}
