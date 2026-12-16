# EQ Configuration Manager

A desktop app for moving EverQuest character configurations across accounts and gaming computers on the same local network. Windows is the target platform, and macOS supports development and testing.

A quick start guide is below, but I'm going to talk about security first.

# Verifying Your Security
I'm not going to tell you how to handle your computer security. I'm going to tell you what I would think about as a
professional software developer.

I would ask the question, "Do I trust this guy I don't even know?"

I might think yes. I might not. If you comfortably trust me, you can safely just install the binary per the directions
below.

However, let's say you pick No, you don't know if you can trust me. You can even tell me you don't trust me. I won't be
offended. You don't know me, after all.

So what I would do is this. I would point my favorite AI engine at my repository and ask it to do a security analysis. I asked
ChatGPT to write a prompt, and it's in the next section. You can use it or not.

If ChatGPT tells you, "Joe's a dick," please let me know how I'm a dick so I can fix it. It's not intentional.

Note that just because the repository checks out doesn't mean the package I built came from the same code. You can always
clone the repository and build it yourself, assuming you have any skill at all to do so.

```
git clone https://github.com/jplflyer/EQConfigurationManager.git
cd EQConfigurationManager
mvn package
# Copy the binary
# Run the batch file
# Profit
```

All that requires you to install Java and mvn. Note that I effectively do the same thing, but I only installed
IntelliJ IDEA and do it there. Same difference.

## ChatGPT Written Prompt for ChatGPT or Other Agents
Please perform an independent security review of the source code in this repository.

This application is intended to help me copy EverQuest character configuration files between computers on my local network. It should discover other computers running the application, allow me to compare and transfer configuration files, and maintain its own application settings.

Please examine the entire repository, including the source code, dependencies, Maven build configuration, packaging instructions, and any scripts.

In particular, look for:

- Collection or transmission of personal information, passwords, credentials, or other sensitive data.
- Communication with external servers or services.
- Access to files unrelated to the application's stated purpose.
- Unauthorized modification or deletion of files.
- Hidden functionality, telemetry, or tracking.
- Installation of additional software or mechanisms that allow the application to run without my knowledge.
- Security vulnerabilities that could allow another computer on my network to access my files or execute commands.
- Suspicious dependencies or build steps.

Do not assume the application is safe simply because its documentation says it is. Verify its actual behavior against the source code.

Explain your findings in language understandable to someone who is not a software developer. Identify any concerns, distinguish serious security risks from ordinary programming deficiencies, and tell me whether you found any behavior inconsistent with the application's stated purpose.

Please also explain the limitations of your review and identify anything you were unable to verify.

# Quick Start Guide
Note: Some of the pages may not continue to look identical
to the screen shots. I'll be updating as I use this for myself
or if people request enhancements.

From each machine you use for EverQuest:

1. Install
  * Download and install the executable at https://www.showpage.org/everquest/EQConfigurationManager.exe
  * Grab setup-firewall.bat at https://www.showpage.org/everquest/setup-firewall.bat

2. Open the Firewall. See the section below about Windows Network Security.

3. Run the executable.

This is a self-contained Java program. The first time you run
the app, you'll get a pop up asking you to name your own machine,
with the Windows host name as the default value. I strongly
encourage you to have all your gaming machines with a name
you'll remember. I always run Dresia from the same computer,
so I named her machine Dresia. I might change it to DresiaWin.

After that, you'll get a page like this:

<img src="images/Startup.png" />

On each machine, click the Peers button:

<img src="images/Peers.png" />

You should see all your windows boxes. If you want the machine
in question to be able to copy configs FROM this machine, click
the checkbox.

Back on the main window, you can expand one of the characters:

<img src="images/PrepareCopy.png" />

Doing so opens the list of computers that have any configurations
for that character. In this case, both Splash and Dresia have
configs for Dresia. (Splash is my Mac I test with.)

If you don't get what you expect, try the Refresh button. Some of this
may still be a little buggy.

Select a machine, hit Copy button, and pick one of the Copy options. They
all go to the same place but in the future may have different
things preselected. If I don't find myself doing that, I'll
end up simplifying.

<img src="images/DoCopy.png" />

Copying From will be filled in. Copying may will be blank.
You can only copy to your local machine -- you can't force a
copy onto another machine. For now, anyway.

Click on or off the other buttons. Be careful about UI files
if the two machines don't have the same resolution monitor!

Hit Copy if you're sure.

Done!

## Windows Network Security
Using the finder, find the bat file downloaded during install. Right-click and select
run as administrator.

What this will do is open two ports in the Windows firewall, one for
broadcasts (used for peer discovery) and one for the REST interface
the peers use to talk to each other. Without this, this app is
worthless to you.

# Developer Information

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

## Package a self-contained app

Run the packaging command on the target operating system with Maven using JDK 21. During `verify`, the selected profile uses that JDK's `jpackage` to bundle the executable JAR, its dependencies, and a Java runtime. The app images are ready to run and can be moved as a whole to another computer with the same operating system and CPU architecture. [JDK 21 packaging documentation](https://docs.oracle.com/en/java/javase/21/docs/specs/man/jpackage.html)

On Windows, run `mvn clean verify -Pwindows`. Launch **EQ Configuration Manager.exe** inside `target/dist/EQ Configuration Manager`.

On macOS, run `mvn clean verify -Pmacos`. Open **EQ Configuration Manager.app** in `target/dist`.

Bundle metadata uses the numeric part of the Maven version. On macOS, a zero major component becomes one to meet the bundle version requirement. The app and its JAR carry the full Maven version. A build without either profile creates the executable JAR alone.

# Local EverQuest installations

On Windows, the app checks `%PUBLIC%\Daybreak Game Company\Installed Games\EverQuest`, normally under `C:\Users\Public`. If your copy is elsewhere, open **Advanced Tools → Open Game Directory** in the EverQuest LaunchPad to find it. Use **Add Folder** to register that folder or another installation. [Daybreak installation locations](https://help.daybreakgames.com/hc/en-us/articles/360033746593-How-Do-I-Repair-or-Uninstall-the-Game) · [Daybreak LaunchPad instructions](https://help.daybreakgames.com/hc/en-us/articles/360001881808-How-do-I-delete-and-regenerate-general-files-for-EverQuest)

The main list combines local characters with characters from online machines that have granted copy access. It shows one row per character, persona class, and EverQuest server, sorted by character name and class. Expand a row to see each machine and installation. Click **Refresh** to rescan local files and reload peer inventories. Peer inventories also refresh automatically.

The inventory comes from top-level `Character_Server.ini` and `UI_Character_Server.ini` filenames, including class-suffixed files such as `UI_Character_Server_WAR.ini`. The scan groups case variants and persona files under one character per server per installation. It reads filenames only. An old file can therefore still appear in the list after a server transfer or rename. If a registered folder is unavailable, the app shows its last saved scan. [Daybreak character filename guide](https://help.daybreakgames.com/hc/en-us/articles/360001881808-How-do-I-delete-and-regenerate-general-files-for-EverQuest) · [Persona filename examples](https://www.redguides.com/community/threads/character-ini-files-are-potentially-changing-due-to-the-persona-changes.88371/)

Newly discovered servers are managed by default. Open **Manage Servers** and clear a server's checkbox to hide its characters in every installation. Check it again to bring back the characters and their saved source assignments.

The app offers to name this machine on startup when a name hasn't been saved. It prefills the system hostname when available. Click **Save** to accept it or edit the field first. You can change the name later under **Machine Name**. Select a character and click **Set Source** to choose this machine, enter the name of another machine, or leave the source unassigned. The same character on the same server shares the assignment across installations. Assignments are local to this app instance, and an imported copy starts unassigned unless you've already set a source for that character.

## macOS test folder

The app checks `~/Library/Application Support/EQConfigurationManager/everquest-test` for manual testing. The Maven tests use their own temporary installation and app data folders. To try discovery with synthetic filenames, create the folder and a pair of empty files, then click **Refresh** in the app.

```sh
eq_test_dir="$HOME/Library/Application Support/EQConfigurationManager/everquest-test"
mkdir -p "$eq_test_dir"
touch "$eq_test_dir/Aster_vox.ini" "$eq_test_dir/UI_Aster_vox_WAR.ini"
```

To pull real files, run the helper from the Mac. It uses `scp` in SFTP mode and requires a reachable OpenSSH Server on the gaming PC. Use your Windows SSH username and the PC's LAN hostname, IP address, or a configured SSH alias. [Microsoft OpenSSH Server setup](https://learn.microsoft.com/en-us/windows-server/administration/openssh/openssh_install_firstuse)

```sh
bash scripts/import-everquest-test.sh player@gaming-pc
bash scripts/import-everquest-test.sh player@gaming-pc '/D:/Games/EverQuest'
```

The script copies top-level INI files with an underscore in their name. Rerunning it replaces matching local filenames and keeps other local files. To keep imports from separate machines apart, supply an absolute local directory as the third argument and register it with **Add Folder**. Click **Refresh** after each import.

# Copy character configurations

For a network copy, open **Peers** on the machine that has the files. In the **Can copy my configs** column, check the box for each machine you want to allow. Each checked machine can select this source in **Copy**. Permissions are saved individually. Clear a machine's checkbox to revoke its access.

On the machine that will receive the files, select a character or expand its row and select a specific source machine, then open **Copy**. The four actions open the same dialog. New-character and different-machine copies start with all categories checked. New-persona copies start with UI and hotkeys checked. Switching back starts with no categories checked.

Choose the source character and persona from a local installation or a machine that has granted it copy access, then choose a destination in a local installation. For a new character or persona, log into it once so EverQuest creates its files, then log out and click **Refresh**. The two machine-move actions also offer to create matching files in a local installation if the persona is missing there. Clear **UI Elements** when you want to keep the layout for a different screen resolution.

The file preview updates when you change the source, destination, or categories. It shows both filenames, what each file contains, and when each copy was last updated in local time. Existing files that will be replaced are flagged in red. Identical files are skipped, and the preview lists any selected categories with no source files. Replaced files are backed up under `copy-backups` in the app data directory.

The app uses the destination's character, server, and persona filenames. Advanced Loot files under `userdata` belong to the character and are shared across personas.

# Local networking

Each instance runs its own HTTP server and has a client for contacting peers directly. The application has no central server or database. Users will explicitly initiate configuration transfers.

Open **Peers** to see machines discovered on the same IPv4 subnet. Each instance sends a UDP broadcast on port 18766 at startup, replies directly to startup messages, and announces itself every 45 seconds and after a machine name change. Peers go offline after two minutes without an announcement. The app checks newly found peers over TCP 18765 at `/api/identity`, and the window displays HTTP reachability separately from UDP presence. The peer list is kept for the current run.

To try discovery, run the app on two computers on the same LAN with the default ports, then open **Peers** on either computer. Use `--app.discovery.enabled=false` to start an instance without LAN discovery. Use **Copy** to start a configuration transfer.

## Windows Firewall

From an Administrator Command Prompt, run `scripts\setup-firewall.bat` to allow inbound TCP 18765 and UDP 18766 on the Private network profile from the local subnet. Run `scripts\remove-firewall.bat` from the same type of prompt to remove those rules.

# Application data

The application directory service creates the directory when first requested.

| Platform | Directory |
| --- | --- |
| Windows | `%LOCALAPPDATA%\EQConfigurationManager` (falls back to `%USERPROFILE%\AppData\Local\EQConfigurationManager`) |
| macOS | `~/Library/Application Support/EQConfigurationManager` |
| Other | `~/.eq-configuration-manager` |

`installations.json` stores registered paths, character inventories, managed server settings, this machine's name and discovery ID, and per-character source assignments. `copy-access.json` stores this machine's copy identity and the peers it has granted copy access. The planned storage files are `config.json` for application settings and `peers.json` for known network peers.

# Licensing
Copyright by me, see the LICENSE file -- I use the MIT open source license.

# Contributing
No, not money. But if you want to help make this tool more useful, there are two basic things you can do:

* Offer feedback for improvements. Maybe indicate which would be really helpful and which are just kinda cool.
* If you're a dev, fork the repo, make the enhancements yourself, and issue Pull Requests. You might have to
ping me in game for me to notice them.

# About AI In Software Development
This program was heavily assisted by Codex, which is OpenAI's agentic development tool. I do not "vibe code". That's
what people who don't know what coding is like do. I'm a professional software developer with 45 years of experience.
I've been programming Java since the late 90s and a wide variety of languages going back to the late 70s.

And I use agentic development <i>heavily</i>.

That being said, if you know how to vibe code at all, great. This is not a professional product I'm asking money for,
and the security requirements are not extensive. Go for it.

If you want to know more about agentic development from someone who uses it professionally, catch me in game.
I'm Sinnder on Agnarr.
