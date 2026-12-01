# Third-party software

Caerbannog is MIT licensed (see `LICENSE`). The installers bundle the components below. Every one is permissively
licensed, or dual-licensed with a permissive option, which is the option Caerbannog uses. Checked against the
desktop app's runtime classpath (versions pinned in the Gradle build files).

| Component | License used |
|---|---|
| Kotlin stdlib, kotlinx (coroutines, serialization, datetime), Compose Multiplatform, Skiko, AndroidX/JetBrains lifecycle and savedstate, Material icons, JSpecify annotations (a runtime dependency of RE2/J) | Apache-2.0 |
| Ktor client, Netty, Gson, Snappy, LZ4, HKDF, Apache Qpid Proton-J, RabbitMQ stream client and credentials | Apache-2.0 (the RabbitMQ stream client is offered under Apache-2.0 or MPL-2.0) |
| Eclipse Paho MQTT 5 client | Eclipse Distribution License 1.0 (BSD-3-Clause); also offered under EPL-2.0 |
| JNA | Apache-2.0 (also offered under LGPL-2.1-or-later) |
| java-keyring, jkeychain, zstd-jni, RE2/J 1.9 (derived from Google RE2 and Go; Copyright The Go Authors and Google; the match preview of the Access view; in `core`, so on the runtime classpath of `desktopApp` and `mcp-server`) | BSD-3-Clause / BSD-2-Clause |
| dbus-java, secret-service, SLF4J | MIT |
| OpenJDK runtime embedded by jpackage | GPL-2.0 with Classpath Exception |

This file and the `licenses/` folder ship inside every installer: the `desktopApp` build copies them into `desktopApp/build/shippedResources/common` (task `prepareShippedNotices`), which becomes the app's `resources` folder (macOS `Caerbannog.app/Contents/app/resources`, Windows `app\resources`, Linux `lib/app/resources`).

The BSD-3-Clause notice of RE2/J (required for binary redistribution, which the installers are) is kept in `licenses/RE2J-LICENSE.txt`. The licence of RE2/J was read from the GitHub tag `re2j-1.9` (the jar carries no LICENSE file; its pom says "Go License", the BSD-3-Clause text of the Go project); the licence of JSpecify 1.0.1 (Apache-2.0) from its pom, both on 2026-11-27.

## Licence texts shipped in `licenses/` (M10-04g)

Checked on 2026-12-01 against the resolved runtime classpath of `desktopApp` (`./gradlew :desktopApp:dependencies --configuration runtimeClasspath`; SLF4J resolves to 2.0.16). Each text is copied unchanged from the source named here; provenance is recorded in this file only, so the shipped texts stay upstream-exact.

| File | Covers | Read from (2026-12-01) |
|---|---|---|
| `licenses/RE2J-LICENSE.txt` | RE2/J 1.9 | see above |
| `licenses/APACHE-2.0.txt` | Apache-2.0 components: Kotlin, kotlinx, Compose, Skiko, AndroidX/JetBrains libraries, Ktor, Netty 4.2.19, Gson 2.14.0, error_prone_annotations 2.48.0, snappy-java 1.1.10.11, at.yawk lz4-java 1.12.0, HKDF 1.1.0, Proton-J 0.35.0, RabbitMQ stream client 1.12.0 and credentials 0.1.0, JNA and jna-platform 5.13.0 (Apache option), JSpecify 1.0.1 | `META-INF/LICENSE` of `proton-j-0.35.0.jar`, byte-identical to https://www.apache.org/licenses/LICENSE-2.0.txt. The licence of `at.yawk.lz4:lz4-java` 1.12.0 (Apache-2.0) was read from its pom. |
| `licenses/NOTICE-proton-j.txt` | Apache Qpid Proton-J 0.35.0 NOTICE (Apache-2.0 section 4(d)) | `META-INF/NOTICE` of `proton-j-0.35.0.jar` |
| `licenses/PAHO-EDL-1.0.txt` | Eclipse Paho MQTT 5 client 1.2.5 (Eclipse Distribution License 1.0, the option Caerbannog uses; the jar's `about.html` offers EPL-2.0 or EDL-1.0) | file `edl-v10` at tag `v1.2.5` of https://github.com/eclipse/paho.mqtt.java |
| `licenses/JAVA-KEYRING-LICENSE.txt` | java-keyring 1.0.4 (BSD-3-Clause; the parent pom says "BSD-3") | file `LICENSE` at commit 5ccf275893 ("release 1.0.4", 2023-08-30) of https://github.com/javakeyring/java-keyring; that repository has no tag for 1.0.4 |
| `licenses/JKEYCHAIN-LICENSE.txt` | jkeychain 1.1.0 (BSD-2-Clause) | `META-INF/LICENSE.txt` of `jkeychain-1.1.0.jar` |
| `licenses/ZSTD-JNI-LICENSE.txt` | zstd-jni 1.5.7-21 (BSD-2-Clause; pom agrees) | file `LICENSE` at tag `v1.5.7-21` of https://github.com/luben/zstd-jni (the jar has no licence entry) |
| `licenses/DBUS-JAVA-LICENSE.txt` | dbus-java-core and dbus-java-transport-native-unixsocket 4.2.1 (MIT) | file `LICENSE` at tag `dbus-java-parent-4.2.1` of https://github.com/hypfvieh/dbus-java |
| `licenses/SECRET-SERVICE-LICENSE.txt` | de.swiesend secret-service 1.8.1-jdk17 (MIT; pom agrees) | file `LICENSE` at tag `v1.8.1-jdk17` of https://github.com/swiesend/secret-service |
| `licenses/SLF4J-LICENSE.txt` | slf4j-api 2.0.16 (MIT) | `META-INF/LICENSE.txt` of `slf4j-api-2.0.16.jar` |
| `licenses/NOTICE-snappy-java.txt` | snappy-java 1.1.10.11 NOTICE (its native library is in the jar; names Google Snappy BSD, Hadoop PureJavaCrc32C Apache-2.0, libstdc++ runtime exception) | file `NOTICE` at tag `v1.1.10.11` of https://github.com/xerial/snappy-java (HTTP 200) |
| `licenses/NETTY-NOTICE.txt` | Netty 4.2.19.Final NOTICE (it says Netty contains modified portions of third-party code, for example jbzip2, jfastlz, JCTools, which the shipped `netty-codec-compression` and `netty-common` jars contain) | file `NOTICE.txt` at tag `netty-4.2.19.Final` of https://github.com/netty/netty (HTTP 200) |
| `licenses/NETTY-LICENSE.<component>.txt` and `licenses/NETTY-NOTICE.harmony.txt` (32 files, listed below the table) | the licence texts of the components named in the Netty NOTICE | every file of the directory `license/` at tag `netty-4.2.19.Final` of https://github.com/netty/netty (HTTP 200 each), unchanged except for the `NETTY-` prefix on the file name |

The 32 Netty component files: `NETTY-LICENSE.aalto-xml.txt`, `NETTY-LICENSE.base64.txt`, `NETTY-LICENSE.boringssl.txt`, `NETTY-LICENSE.bouncycastle.txt`, `NETTY-LICENSE.brotli4j.txt`, `NETTY-LICENSE.caliper.txt`, `NETTY-LICENSE.commons-lang.txt`, `NETTY-LICENSE.commons-logging.txt`, `NETTY-LICENSE.compress-lzf.txt`, `NETTY-LICENSE.dnsinfo.txt`, `NETTY-LICENSE.harmony.txt`, `NETTY-LICENSE.hpack.txt`, `NETTY-LICENSE.hyper-hpack.txt`, `NETTY-LICENSE.jboss-marshalling.txt`, `NETTY-LICENSE.jbzip2.txt`, `NETTY-LICENSE.jctools.txt`, `NETTY-LICENSE.jfastlz.txt`, `NETTY-LICENSE.jsr166y.txt`, `NETTY-LICENSE.jzlib.txt`, `NETTY-LICENSE.libdivsufsort.txt`, `NETTY-LICENSE.log4j.txt`, `NETTY-LICENSE.lz4.txt`, `NETTY-LICENSE.lzma-java.txt`, `NETTY-LICENSE.mvn-wrapper.txt`, `NETTY-LICENSE.nghttp2-hpack.txt`, `NETTY-LICENSE.protobuf.txt`, `NETTY-LICENSE.quiche.txt`, `NETTY-LICENSE.slf4j.txt`, `NETTY-LICENSE.snappy.txt`, `NETTY-LICENSE.webbit.txt`, `NETTY-LICENSE.zstd-jni.txt`, `NETTY-NOTICE.harmony.txt`.

Notes. JNA is used under its Apache-2.0 option (its jar `META-INF/LICENSE` is only a pointer to the licence choice), so only the Apache text ships for it; the LGPL option is not used. The Netty NOTICE refers to files in `license/` (for example `license/LICENSE.jbzip2.txt`); in this repository each of those is stored as `licenses/NETTY-<original name>` (`licenses/NETTY-LICENSE.jbzip2.txt`), so the paths in the NOTICE map to the same names with the `NETTY-` prefix. The whole upstream `license/` directory is shipped, not a hand-picked subset. Netty's `LICENSE.snappy.txt` carries the same Google Snappy BSD text as `COPYING` of google/snappy (compared on 2026-12-01; they differ only in indentation, and `COPYING` adds a section on licences of benchmark test data that is not part of the code). Gson 2.14.0 (tag `gson-parent-2.14.0`) and lz4-java 1.12.0 have no upstream NOTICE file (checked on 2026-12-01), so there is nothing to ship for them beyond Apache-2.0. `licenses/SLF4J-LICENSE.txt` and `licenses/NOTICE-snappy-java.txt` have CRLF line endings upstream; `.gitattributes` (`licenses/** -text`) keeps every file in `licenses/` byte-exact on every checkout. The licence texts of the OpenJDK runtime are added by jpackage itself.

Test-only dependencies (JUnit, Testcontainers 2.0.5 (MIT, from M2-10; modules `testcontainers`, `testcontainers-junit-jupiter`, `testcontainers-rabbitmq`), Ktor mock engine, and, from M8-13, `com.rabbitmq:amqp-client` 5.37.0, the RabbitMQ Java AMQP 0-9-1 client; used under its Apache-2.0 license option, the client being offered under Apache-2.0, MPL-2.0 or GPL-2.0-or-later) are not shipped in the installers. `amqp-client` is added to test source sets only (approved by the product owner on 2026-11-09) and must never appear on the runtime classpath of `desktopApp` or `mcp-server`.

The application icon (`desktopApp/src/main/resources/rabbit.png` and `rabbit.icns`) is original artwork made for this project and covered by the MIT license; it is not the RabbitMQ logo.
