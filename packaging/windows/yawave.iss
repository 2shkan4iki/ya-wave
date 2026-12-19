; YaWave Windows Installer (Inno Setup 6)
; Built via:
;   ISCC.exe /DAppVersion=1.0.0-beta.2.1 /DSourceDir=... /DOutputDir=... /DOutputBaseFilename=ya-wave-1.0.0-beta.2.1-windows-x64 packaging\windows\yawave.iss

#ifndef AppVersion
  #define AppVersion "1.0.0-beta.2.1"
#endif

#ifndef SourceDir
  #define SourceDir "..\..\desktopApp\build\compose\binaries\main-release\app\YaWave"
#endif

#ifndef OutputDir
  #define OutputDir "..\..\dist\windows"
#endif

#ifndef OutputBaseFilename
  #define OutputBaseFilename "ya-wave-" + AppVersion + "-windows-x64"
#endif

#define AppName "YaWave"
#define AppPublisher "YaWave"
#define AppURL "https://github.com/2shkan4iki/ya-wave"
#define AppExeName "YaWave.exe"
#define SyncHostPort "41731"
#define MdnsPort "5353"

#if !FileExists(SourceDir + "\app\resources\ffmpeg\ffmpeg.exe")
  #error Windows app image is missing FFmpeg. Rebuild with :desktopApp:createReleaseDistributable.
#endif

[Setup]
; Double opening brace escapes '{' in Inno Setup so the GUID is stable across updates
AppId={{9D74F2C1-6E3B-4C9A-9F8E-3B2E7A14D8C0}
AppName={#AppName}
AppVersion={#AppVersion}
AppVerName={#AppName} {#AppVersion}
AppPublisher={#AppPublisher}
AppPublisherURL={#AppURL}
AppSupportURL={#AppURL}/issues
AppUpdatesURL={#AppURL}/releases
DefaultDirName={autopf}\{#AppName}
DefaultGroupName={#AppName}
DisableProgramGroupPage=yes
LicenseFile=..\..\LICENSE
PrivilegesRequired=lowest
PrivilegesRequiredOverridesAllowed=dialog
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
OutputDir={#OutputDir}
OutputBaseFilename={#OutputBaseFilename}
SetupIconFile=..\..\desktopApp\src\main\resources\yawave.ico
UninstallDisplayIcon={app}\{#AppExeName}
Compression=lzma2/max
SolidCompression=yes
WizardStyle=modern
CloseApplications=yes
RestartApplications=yes

[Languages]
Name: "russian"; MessagesFile: "compiler:Languages\Russian.isl"
Name: "english"; MessagesFile: "compiler:Default.isl"

[CustomMessages]
russian.FirewallRuleTask=Разрешить синхронизацию в локальной сети (брандмауэр Windows, потребуется UAC)
english.FirewallRuleTask=Allow local network sync in Windows Firewall (requires UAC prompt)
russian.FirewallRuleStatus=Настройка правил брандмауэра Windows...
english.FirewallRuleStatus=Configuring Windows Firewall rules...

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; GroupDescription: "{cm:AdditionalIcons}"; Flags: unchecked
Name: "firewallrule"; Description: "{cm:FirewallRuleTask}"

[Files]
Source: "{#SourceDir}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{autoprograms}\{#AppName}"; Filename: "{app}\{#AppExeName}"; AppUserModelID: "YaWave.Desktop"
Name: "{autodesktop}\{#AppName}"; Filename: "{app}\{#AppExeName}"; Tasks: desktopicon; AppUserModelID: "YaWave.Desktop"

[Registry]
Root: HKA; Subkey: "Software\Classes\yawave-sync"; ValueType: string; ValueName: ""; ValueData: "URL:YaWave Sync Protocol"; Flags: uninsdeletekey
Root: HKA; Subkey: "Software\Classes\yawave-sync"; ValueType: string; ValueName: "URL Protocol"; ValueData: ""
Root: HKA; Subkey: "Software\Classes\yawave-sync\DefaultIcon"; ValueType: string; ValueName: ""; ValueData: """{app}\{#AppExeName}"",0"
Root: HKA; Subkey: "Software\Classes\yawave-sync\shell\open\command"; ValueType: string; ValueName: ""; ValueData: """{app}\{#AppExeName}"" ""%1"""
Root: HKA; Subkey: "Software\YaWave"; ValueType: dword; ValueName: "FirewallRuleAdded"; ValueData: 1; Tasks: firewallrule; Flags: uninsdeletevalue uninsdeletekeyifempty

[Run]
Filename: "{sys}\cmd.exe"; Parameters: "/c """"{sys}\netsh.exe"" advfirewall firewall delete rule name=""YaWave Sync (TCP)"" & ""{sys}\netsh.exe"" advfirewall firewall delete rule name=""YaWave Sync (UDP)"" & ""{sys}\netsh.exe"" advfirewall firewall add rule name=""YaWave Sync (TCP)"" dir=in action=allow program=""{app}\{#AppExeName}"" protocol=TCP localport={#SyncHostPort} profile=private,domain remoteip=localsubnet enable=yes & ""{sys}\netsh.exe"" advfirewall firewall add rule name=""YaWave Sync (UDP)"" dir=in action=allow program=""{app}\{#AppExeName}"" protocol=UDP localport={#MdnsPort} profile=private,domain remoteip=localsubnet enable=yes"""; Verb: "runas"; StatusMsg: "{cm:FirewallRuleStatus}"; Tasks: firewallrule; Flags: shellexec runhidden waituntilterminated skipifsilent
Filename: "{app}\{#AppExeName}"; Description: "{cm:LaunchProgram,{#StringChange(AppName, '&', '&&')}}"; Flags: nowait postinstall skipifsilent

[UninstallRun]
Filename: "{sys}\cmd.exe"; Parameters: "/c """"{sys}\netsh.exe"" advfirewall firewall delete rule name=""YaWave Sync (TCP)"" & ""{sys}\netsh.exe"" advfirewall firewall delete rule name=""YaWave Sync (UDP)"""""; Verb: "runas"; RunOnceId: "RemoveFirewallRules"; Check: HasFirewallRule; Flags: shellexec runhidden waituntilterminated

[Code]
function HasFirewallRule: Boolean;
var
  ResultCode: Integer;
begin
  Result := False;
  if not RegValueExists(HKA, 'Software\YaWave', 'FirewallRuleAdded') then
    Exit;
  if Exec(ExpandConstant('{sys}\netsh.exe'), 'advfirewall firewall show rule name="YaWave Sync (TCP)"', '', SW_HIDE, ewWaitUntilTerminated, ResultCode) and (ResultCode = 0) then
  begin
    Result := True;
    Exit;
  end;
  if Exec(ExpandConstant('{sys}\netsh.exe'), 'advfirewall firewall show rule name="YaWave Sync (UDP)"', '', SW_HIDE, ewWaitUntilTerminated, ResultCode) and (ResultCode = 0) then
    Result := True;
end;
