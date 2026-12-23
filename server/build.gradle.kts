import org.gradle.api.tasks.testing.logging.TestLogEvent.*
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.allopen)
    alias(libs.plugins.ksp)
    alias(libs.plugins.micronaut.application)
    alias(libs.plugins.kover)
}

repositories {
    // sympauthy-design is not published as a package, so a release is read from the archive GitHub serves for its
    // tag. Only that module is looked for there, and it is looked for nowhere else.
    exclusiveContent {
        forRepository {
            ivy {
                name = "sympauthyDesignTags"
                url = uri("https://github.com/sympauthy/sympauthy-design/archive/refs/tags")
                patternLayout {
                    artifact("v[revision].[ext]")
                }
                metadataSources {
                    artifact()
                }
            }
        }
        filter {
            includeModule("com.sympauthy", "sympauthy-design")
        }
    }
}

dependencies {
    // Kotlin
    implementation(libs.kotlin.reflect)
    implementation(libs.kotlin.stdlib.jdk8)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.rx3)
    implementation("io.micronaut.kotlin:micronaut-kotlin-runtime")
    implementation("io.micronaut.kotlin:micronaut-kotlin-extension-functions") {
        // micronaut-kotlin-extension-functions transitively pulls in micronaut-jackson-databind, which ships a
        // GraalVM JacksonDatabindFeature referencing PropertyNamingStrategy$UpperCamelCaseStrategy — an inner class
        // removed in Jackson 2.21. Since this project uses micronaut-serde-jackson, micronaut-jackson-databind is
        // not needed and must be excluded to allow the native image build to succeed.
        exclude(group = "io.micronaut", module = "micronaut-jackson-databind")
    }

    // Micronaut
    implementation("io.micronaut:micronaut-runtime")
    ksp("io.micronaut:micronaut-inject-java")

    // R2DBC Database
    api("io.micronaut.data:micronaut-data-r2dbc")
    api(libs.jakarta.persistence.api)
    ksp("io.micronaut.data:micronaut-data-processor")

    // Database migration
    api("io.micronaut.flyway:micronaut-flyway")

    // H2: R2DBC + JDBC for migration
    api("io.r2dbc:r2dbc-h2")

    // PostgreSQL: R2DBC + JDBC for migration
    api("org.postgresql:r2dbc-postgresql")
    api("org.flywaydb:flyway-database-postgresql")
    api("org.postgresql:postgresql")

    // HTTP server
    ksp("io.micronaut.jaxrs:micronaut-jaxrs-processor")
    implementation("io.micronaut:micronaut-http-client")

    // HTTP client
    implementation("io.micronaut:micronaut-http-client")

    // Validation
    ksp("io.micronaut:micronaut-http-validation")
    implementation("io.micronaut.validation:micronaut-validation")

    // Security
    ksp("io.micronaut.security:micronaut-security-processor")
    implementation("io.micronaut.security:micronaut-security")
    implementation("io.micronaut.security:micronaut-security-oauth2")
    implementation("io.micronaut.security:micronaut-security-jwt")
    implementation(libs.bouncycastle.bcprov)
    // WebAuthn: verifying the passkeys a person registers and signs in with. See docs/design/technology.md.
    implementation(libs.webauthn4j.core)

    // Reactive programming
    implementation("io.micronaut.rxjava3:micronaut-rxjava3")
    implementation("io.micronaut.rxjava3:micronaut-rxjava3-http-client")

    // Views rendering
    implementation("io.micronaut.views:micronaut-views-freemarker")

    // Mail templating
    implementation("io.micronaut.email:micronaut-email-template")
    // The mail templates call back into the bundle through FreeMarker's method model.
    implementation(libs.freemarker)

    // Mail sending (SMTP)
    implementation("io.micronaut.email:micronaut-email-javamail")
    // The SMTP reply a refusal carries is read off its own exceptions, to tell a retry from a give-up.
    implementation("org.eclipse.angus:angus-mail")

    // Serialization/Deserialization
    ksp("io.micronaut.serde:micronaut-serde-processor")
    implementation("io.micronaut.serde:micronaut-serde-jackson")
    // The type the HTTP server registers a handler for, so that ExceptionHandlerFactory can replace it.
    compileOnly("tools.jackson.core:jackson-core")

    // Logging
    // Compiled against, because the appender in front of the console is the server's own subclass.
    implementation("ch.qos.logback:logback-classic")

    // API documentation
    ksp("io.micronaut.openapi:micronaut-openapi")
    // Must be implementation (not compileOnly) so annotation classes are available at runtime.
    // OpenApiController reads @OpenAPIDefinition via reflection to derive the generated spec filename.
    implementation("io.micronaut.openapi:micronaut-openapi-annotations")

    // YAML: for configuration
    runtimeOnly("org.yaml:snakeyaml")

    // JsonPath: for user info extraction
    implementation(libs.json.path)

    // Health & Liveness endpoints
    implementation("io.micronaut:micronaut-management")

    // Telemetry. See docs/design/telemetry.md.
    implementation("io.micronaut.tracing:micronaut-tracing-opentelemetry-http")
    // Compiled against, since the record of security events is sent by an exporter copied from the SDK's own.
    implementation("io.opentelemetry:opentelemetry-exporter-otlp") {
        // The JDK's sender replaces OkHttp's. A sender is chosen by what is on the classpath, so excluding this
        // one and adding the JDK's is the whole switch.
        exclude(group = "io.opentelemetry", module = "opentelemetry-exporter-sender-okhttp")
    }
    runtimeOnly("io.opentelemetry:opentelemetry-exporter-sender-jdk")
    // Named by logback.xml, and detached by the server when telemetry is off.
    implementation("io.opentelemetry.instrumentation:opentelemetry-logback-appender-1.0")
    // A query's span, opened from r2dbc-proxy's callbacks by an instrumenter of the server's own, and its
    // statement sanitized by the instrumentation's own analyzer.
    implementation(libs.r2dbc.proxy)
    implementation("io.opentelemetry.instrumentation:opentelemetry-instrumentation-api")
    implementation("io.opentelemetry.instrumentation:opentelemetry-instrumentation-api-incubator")
    implementation("io.opentelemetry.semconv:opentelemetry-semconv")

    // Expression evaluation: for the rules a deployment writes
    implementation(libs.evalex)

    // Testing
    kspTest("io.micronaut:micronaut-inject-java")
    testImplementation("io.micronaut.test:micronaut-test-junit5")
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    // UtcTimeZoneListener is a launcher service, so the launcher API has to be compiled against.
    testImplementation(libs.junit.platform.launcher)
    testImplementation(libs.mockk)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mock.webserver)
    // An authenticator and a browser emulated in memory, which register and sign with real keys.
    testImplementation(libs.webauthn4j.test)
    // The bytecode of a controller, which a test reads for the calls each route makes.
    testImplementation(libs.asm)
    testImplementation(kotlin("test"))
    // The PostgreSQL a repository test runs against is a container, so the default `test` task requires
    // Docker. See docs/standards/testing-standard.md.
    testImplementation(libs.testcontainers)
    testImplementation(libs.testcontainers.postgresql)
}

application {
    mainClass.set("com.sympauthy.Application")
}

java {
    sourceCompatibility = JavaVersion.VERSION_25
}

kotlin {
    sourceSets.main {
        kotlin.srcDir("build/generated/ksp/main/kotlin")
    }
    sourceSets.test {
        kotlin.srcDir("build/generated/ksp/test/kotlin")
    }
}

micronaut {
    runtime("netty")
    testRuntime("junit5")
    processing {
        incremental(true)
        annotations("com.sympauthy.*")
    }
}

graalvmNative {
    toolchainDetection.set(true)
    metadataRepository {
        enabled = true
    }
    binaries {
        named("main") {
            verbose.set(true)
            // Every dialect's migration folder. See docs/standards/native-image-standard.md.
            buildArgs.add("-Dflyway.locations=classpath:databases/postgresql,classpath:databases/h2")
            // Every locale's data, not only the build machine's: a language a person may pick for a claim of
            // type locale is named in that language.
            buildArgs.add("-H:+IncludeAllLocales")
            // Increase per-method compilation timeout from default 300s to 900s.
            // macOS ARM64 CI runners can be slow enough to hit the default limit.
            buildArgs.add("-H:CompilationExpirationPeriod=900")
        }
    }
}

ksp {
    // Configuration for Swagger
    // https://micronaut-projects.github.io/micronaut-openapi/snapshot/guide/#swaggerui
    arg(
        "micronaut.openapi.views.spec",
        "swagger-ui.enabled=true,swagger-ui.theme=material,swagger-ui.spec.url=../openapi.yml,swagger-ui.oauth2.usePkceWithAuthorizationCodeGrant=true"
    )
}

tasks {
    compileKotlin {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_25)
        }
    }
    compileTestKotlin {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_25)
        }
    }
    withType<Test> {
        useJUnitPlatform()
        testLogging {
            events(
                PASSED, SKIPPED, FAILED, STANDARD_ERROR, STANDARD_OUT
            )
        }
    }
    withType<Jar> {
        duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    }
    processResources {
        // Read at configuration time: reaching `project` while the task runs is deprecated.
        val expandedProperties = mapOf("version" to project.version.toString())
        inputs.properties(expandedProperties)
        filesMatching("application.yml") {
            expand(expandedProperties)
        }
    }
}

// --- Design system ------------------------------------------------------------------------------
// The tokens and the marks BrandTokenResolver and BrandManager read are the design system's own files, taken
// from the one version gradle/libs.versions.toml declares. See docs/design/branding.md.
val designSystem: Configuration = configurations.create("designSystem") {
    isCanBeConsumed = false
    isTransitive = false
}

dependencies {
    designSystem("com.sympauthy:sympauthy-design:${libs.versions.sympauthy.design.get()}@zip")
}

val syncDesignSystem = tasks.register<Sync>("syncDesignSystem") {
    description = "Places the design system's tokens and marks as the resources the server reads."
    group = "build"
    // The design system's names for its files, and the server's. The marks are named by what /branding answers.
    val resourcesByFile = mapOf(
        "tokens.json" to "tokens.json",
        "logos/sympauthy-favicon.svg" to "icon.svg",
        "logos/sympauthy-icon.svg" to "logo.svg",
        "logos/sympauthy-icon-dark.svg" to "logo-dark.svg",
        // The marks a mail shows: a mail client does not draw an SVG.
        "logos/icon-192.png" to "logo.png",
        "logos/icon-dark-512.png" to "logo-dark.png"
    )
    inputs.property("resourcesByFile", resourcesByFile)
    // Every file of the archive is a source and is excluded here rather than by an include pattern: a task whose
    // patterns match nothing is skipped as having no source, before the check below could run.
    from(provider { zipTree(designSystem.singleFile) }) {
        includeEmptyDirs = false
        eachFile {
            // An archive holds everything under one directory, named after the repository and the version.
            val resource = resourcesByFile[relativePath.segments.drop(1).joinToString("/")]
            if (resource == null) exclude() else relativePath = RelativePath(true, "branding", resource)
        }
    }
    into(layout.buildDirectory.dir("generated/design-system"))
    // A file left out of a tag is no failure to a copy, and would otherwise only show once the server reads it.
    doLast {
        val missing = resourcesByFile.filterValues { !destinationDir.resolve("branding/$it").exists() }.keys
        if (missing.isNotEmpty()) {
            throw GradleException("${designSystem.singleFile.name} does not hold ${missing.joinToString(", ")}.")
        }
    }
}

sourceSets {
    main {
        resources.srcDir(syncDesignSystem)
    }
}

// --- OpenAPI contract sharing -------------------------------------------------------------------
// micronaut-openapi generates the HTTP contract as part of `kspKotlin`, writing it under
// build/generated/ksp/main/resources/META-INF/swagger/sympauthy-<info.version>.yml (the file name
// tracks the OpenAPI `info.version`, not the project version). Republish it at a stable, versionless
// path (build/openapi/openapi.yml) and expose it as a consumable Gradle artifact, which a client is
// generated from. See docs/standards/openapi-standard.md.
val syncOpenApiSpec = tasks.register<Sync>("syncOpenApiSpec") {
    description = "Publishes the generated OpenAPI spec to build/openapi/openapi.yml for downstream consumers."
    group = "openapi"
    dependsOn(tasks.named("kspKotlin"))
    from(layout.buildDirectory.dir("generated/ksp/main/resources/META-INF/swagger")) {
        include("*.yml")
        rename(".+\\.yml", "openapi.yml")
    }
    into(layout.buildDirectory.dir("openapi"))
}

// A consumable-only configuration carrying the published spec, wired to build via syncOpenApiSpec. The
// integration-tests module depends on `project(":server", configuration = "openApiSpec")` to obtain the
// contract with a proper task dependency (no reaching into another project's build directory by path).
val openApiSpec: Configuration = configurations.create("openApiSpec") {
    isCanBeConsumed = true
    isCanBeResolved = false
}

artifacts {
    add(openApiSpec.name, layout.buildDirectory.file("openapi/openapi.yml")) {
        builtBy(syncOpenApiSpec)
    }
}
