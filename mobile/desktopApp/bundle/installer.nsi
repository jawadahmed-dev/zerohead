; Same HKCU entry and directory as desktop/bundle/windows/installer.nsi.
Unicode true
RequestExecutionLevel user
SetCompressor /SOLID lzma
!include MUI2.nsh
!include FileFunc.nsh
!include LogicLib.nsh
!define DIR "$LOCALAPPDATA\Programs\zerohead-desktop"
!define EXE "$INSTDIR\zerohead-desktop.exe"
!define KEY "Software\Microsoft\Windows\CurrentVersion\Uninstall\zerohead"
!define LINK "Software\Classes\zerohead"
Name "zerohead"
OutFile "${OUTPUT}"
InstallDir "${DIR}"
Icon "..\..\..\desktop\icons\icon.ico"
!insertmacro MUI_PAGE_INSTFILES
!define MUI_FINISHPAGE_RUN "${EXE}"
!insertmacro MUI_PAGE_FINISH
!insertmacro MUI_UNPAGE_INSTFILES
!insertmacro MUI_LANGUAGE "English"
Function .onInit
  ${GetParameters} $0
  ClearErrors
  ${GetOptions} $0 "/P" $1
  IfErrors +2
  SetSilent silent
FunctionEnd
Section
  SetRegView 64
  StrCpy $INSTDIR "${DIR}"
  ${GetParameters} $0
  ClearErrors
  ${GetOptions} $0 "/STAGE" $1
  ${IfNot} ${Errors}
    ; Only extract, into the updater's fresh temporary directory. Ignore /D in both modes.
    StrCpy $INSTDIR "$EXEDIR\new"
    IfFileExists "$INSTDIR\*.*" 0 +2
    Abort
  ${Else}
    Delete "${EXE}"
    IfFileExists "${EXE}" 0 +3
    MessageBox MB_OK "Quit zerohead from the tray and try again." /SD IDOK
    Abort
    Delete "$INSTDIR\zerohead.exe"
    RMDir /r "$INSTDIR\app"
    RMDir /r "$INSTDIR\runtime"
  ${EndIf}
  SetOutPath "$INSTDIR"
  File /r "${IMAGE}\*"
  WriteUninstaller "$INSTDIR\uninstall.exe"
  ${If} $INSTDIR == "${DIR}"
    WriteRegStr HKCU "Software\zerohead\zerohead" "" "$INSTDIR"
    WriteRegStr HKCU "${KEY}" "MainBinaryName" "zerohead-desktop.exe"
    WriteRegStr HKCU "${KEY}" "DisplayName" "zerohead"
    WriteRegStr HKCU "${KEY}" "DisplayVersion" "${VERSION}"
    WriteRegStr HKCU "${KEY}" "Publisher" "zerohead"
    WriteRegStr HKCU "${KEY}" "InstallLocation" '"$INSTDIR"'
    WriteRegStr HKCU "${KEY}" "DisplayIcon" "${EXE}"
    WriteRegStr HKCU "${KEY}" "UninstallString" '"$INSTDIR\uninstall.exe"'
    WriteRegStr HKCU "${KEY}" "QuietUninstallString" '"$INSTDIR\uninstall.exe" /S'
    WriteRegStr HKCU "${LINK}" "" "URL:zerohead"
    WriteRegStr HKCU "${LINK}" "URL Protocol" ""
    WriteRegStr HKCU "${LINK}\shell\open\command" "" '"${EXE}" "%1"'
    CreateShortCut "$SMPROGRAMS\zerohead.lnk" "${EXE}"
    CreateShortCut "$DESKTOP\zerohead.lnk" "${EXE}"
    ${GetParameters} $0
    ClearErrors
    ${GetOptions} $0 "/R" $1
    IfErrors +2
    Exec '"${EXE}"'
  ${EndIf}
SectionEnd
Section Uninstall
  SetRegView 64
  StrCmp $INSTDIR "${DIR}" +2
  Abort
  ${GetParameters} $0
  ClearErrors
  ${GetOptions} $0 "/UPDATE" $1
  ${If} ${Errors}
    ClearErrors
    ${If} ${Silent}
      ExecWait '"$INSTDIR\app\resources\zerohead.exe" service uninstall --from-app --json' $1
    ${Else}
      ExecWait '"${EXE}" --remove' $1
    ${EndIf}
    IfErrors 0 +2
    Abort
    StrCmp $1 0 +2
    Abort
    Delete "${EXE}"
    IfFileExists "${EXE}" 0 +3
    MessageBox MB_OK "Quit zerohead from the tray and try again." /SD IDOK
    Abort
    DeleteRegValue HKCU "Software\Microsoft\Windows\CurrentVersion\Run" "zerohead"
    DeleteRegKey HKCU "${LINK}"
    DeleteRegKey HKCU "${KEY}"
    DeleteRegKey HKCU "Software\zerohead\zerohead"
    DeleteRegKey /ifempty HKCU "Software\zerohead"
    Delete "$SMPROGRAMS\zerohead.lnk"
    Delete "$DESKTOP\zerohead.lnk"
  ${EndIf}
  Delete "${EXE}"
  RMDir /r "$INSTDIR\app"
  RMDir /r "$INSTDIR\runtime"
  Delete "$INSTDIR\uninstall.exe"
  RMDir "$INSTDIR"
SectionEnd
