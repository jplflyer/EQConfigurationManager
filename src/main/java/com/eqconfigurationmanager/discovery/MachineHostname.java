package com.eqconfigurationmanager.discovery;

import java.net.InetAddress;
import java.net.UnknownHostException;

public final class MachineHostname {

    private MachineHostname() {}

    public static String detect() {
        String computerName = System.getenv("COMPUTERNAME");
        if (computerName != null && !computerName.isBlank()) {
            return computerName.strip();
        }
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (UnknownHostException e) {
            return "";
        }
    }
}
