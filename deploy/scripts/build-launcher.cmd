@echo off
setlocal
pushd "%~dp0..\.."
"%SystemRoot%\Microsoft.NET\Framework64\v4.0.30319\csc.exe" /nologo /target:winexe /platform:x64 /optimize+ /codepage:65001 /r:System.Windows.Forms.dll /r:System.Drawing.dll /r:System.Web.Extensions.dll /win32icon:deploy\scripts\parking.ico /out:MRParking.exe deploy\scripts\ParkingLauncher.cs
set "rc=%errorlevel%"
popd
exit /b %rc%
