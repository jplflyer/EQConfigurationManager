@echo off
setlocal

netsh advfirewall firewall show rule name="EQ Configuration Manager HTTP (TCP 18765)" >nul 2>&1
if not errorlevel 1 (
    netsh advfirewall firewall delete rule name="EQ Configuration Manager HTTP (TCP 18765)" dir=in
    if errorlevel 1 exit /b 1
)

netsh advfirewall firewall show rule name="EQ Configuration Manager Discovery (UDP 18766)" >nul 2>&1
if not errorlevel 1 (
    netsh advfirewall firewall delete rule name="EQ Configuration Manager Discovery (UDP 18766)" dir=in
    if errorlevel 1 exit /b 1
)

exit /b 0
