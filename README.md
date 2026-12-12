# EQ Configuration Manager

A desktop app for moving EverQuest character configurations across accounts and gaming computers on the same local network. Windows is the target platform, and macOS supports development and testing.

## Build and run

Use JDK 21 and Maven 3.6.3 or later. Check that `java -version` and `mvn -version` both report Java 21. On macOS with multiple JDKs installed, run:

```sh
export JAVA_HOME="$(/usr/libexec/java_home -v 21)"
export PATH="$JAVA_HOME/bin:$PATH"
```

From the project root:

```sh
mvn verify
java -jar target/eq-configuration-manager-0.1.0-SNAPSHOT.jar
```

The Swing window opens once embedded Tomcat starts on TCP port 18765. Startup and application logs go to the terminal. Closing the window shuts down the application and its HTTP server.

Check the REST endpoint with `curl http://localhost:18765/api/identity`:

```json
{"name":"EQ Configuration Manager","version":"0.1.0-SNAPSHOT"}
```

The JUnit 5 startup test starts embedded Tomcat on a temporary loopback port with the window disabled and verifies the response over HTTP.

## Local networking

Each instance runs its own HTTP server and has a client for contacting peers directly. The application has no central server or database. Users will explicitly initiate configuration transfers.

The planned discovery protocol uses UDP broadcast on port 18766. The design calls for a broadcast on startup, responses to startup broadcasts, announcements every 45 seconds or when updates become available, and a two-minute offline timeout. Initial peer status queries are planned over HTTP. Discovery, transfers, and EverQuest file parsing are future work.

### Windows Firewall

From an Administrator Command Prompt, run `scripts\setup-firewall.bat` to allow inbound TCP 18765 and UDP 18766 on the Private network profile from the local subnet. Run `scripts\remove-firewall.bat` from the same type of prompt to remove those rules. The UDP rule prepares for discovery in a future release.

## Application data

The application directory service creates the directory when first requested.

| Platform | Directory |
| --- | --- |
| Windows | `%LOCALAPPDATA%\EQConfigurationManager` (falls back to `%USERPROFILE%\AppData\Local\EQConfigurationManager`) |
| macOS | `~/Library/Application Support/EQConfigurationManager` |
| Other | `~/.eq-configuration-manager` |

The planned storage files are `config.json` for application settings and `peers.json` for known peers.
