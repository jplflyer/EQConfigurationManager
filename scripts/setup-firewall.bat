@echo off
setlocal

netsh advfirewall firewall show rule name="EQ Configuration Manager HTTP (TCP 18765)" >nul 2>&1
if errorlevel 1 (
    netsh advfirewall firewall add rule name="EQ Configuration Manager HTTP (TCP 18765)" dir=in action=allow protocol=TCP localport=18765 profile=private remoteip=localsubnet
    if errorlevel 1 exit /b 1
)

netsh advfirewall firewall show rule name="EQ Configuration Manager Discovery (UDP 18766)" >nul 2>&1
if errorlevel 1 (
    netsh advfirewall firewall add rule name="EQ Configuration Manager Discovery (UDP 18766)" dir=in action=allow protocol=UDP localport=18766 profile=private remoteip=localsubnet
    if errorlevel 1 exit /b 1
)

exit /b 0
