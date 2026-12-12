# EQ Configuration Manager

- Build and test with JDK 21 and Maven. Run `mvn verify` before handing off changes.
- Use Spring-managed components for dependency injection and lifecycle. Create and update Swing components on the Event Dispatch Thread. Keep network and file I/O off that thread.
- Resolve application-owned paths through the application directory service. Keep Windows support and macOS development in mind when working with files and launch behavior.
- Each instance is a peer with its own HTTP client and server. The default HTTP port is TCP 18765. Peer discovery is reserved for UDP broadcast on port 18766. Keep configuration transfers user-initiated.
- Keep the startup test runnable without a desktop session. Use a temporary loopback port in server tests.
- Keep dependencies minimal. Exclude generated build output and local IDE files from source control.
