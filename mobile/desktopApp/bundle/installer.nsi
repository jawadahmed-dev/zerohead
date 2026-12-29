; Same HKCU entry and directory as desktop/bundle/windows/installer.nsi.
;
; The app that is there is not touched until the new one is unpacked beside it and has opened there.
; Then zerohead-app-update moves the one away and the other in (`windows_step` in
; crates/update/desktop/main.rs). Whenever the computer is switched off, it has an app that starts, or
; its next login (RunOnce) or the next setup repairs it.
Unicode true
RequestExecutionLevel user
SetCompressor /SOLID lzma
!include MUI2.nsh
!include FileFunc.nsh
!include LogicLib.nsh
!define DIR "$LOCALAPPDATA\Programs\zerohead-desktop"
!define WORK "$LOCALAPPDATA\Programs\.zerohead-setup1"
!define EXE "$INSTDIR\zerohead-desktop.exe"
; Outside of what is moved, and the login after a cut starts it from here.
!define HELPERS "$LOCALAPPDATA\zerohead-desktop"
!define HELPER "${VERSION}-zerohead-app-update.exe"
!define KEY "Software\Microsoft\Windows\CurrentVersion\Uninstall\zerohead"
!define LINK "Software\Classes\zerohead"
!define ONCE "Software\Microsoft\Windows\CurrentVersion\RunOnce"
Name "zerohead"
OutFile "${OUTPUT}"
InstallDir "${DIR}"
Icon "..\..\..\desktop\icons\icon.ico"
!insertmacro MUI_PAGE_INSTFILES
!define MUI_FINISHPAGE_RUN "${EXE}"
!insertmacro MUI_PAGE_FINISH
!insertmacro MUI_UNPAGE_INSTFILES
!insertmacro MUI_LANGUAGE "English"

; What Windows knows of the app. The uninstaller does the same for /REGISTER, which the login after a
; setup that was cut short gives it.
!macro Register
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
  ; The folder the app starts in, and with it a browser that the app opens. Were it the app's own, no
  ; update could move that while the browser is open.
  SetOutPath "$PROFILE"
  CreateShortCut "$SMPROGRAMS\zerohead.lnk" "${EXE}"
  CreateShortCut "$DESKTOP\zerohead.lnk" "${EXE}"
  DeleteRegValue HKCU "${ONCE}" "zerohead-repair"
!macroend

; A program that runs cannot be opened to be written.
!macro Look NAME
  ${If} ${FileExists} "${DIR}\${NAME}"
    ClearErrors
    FileOpen $4 "${DIR}\${NAME}" a
    ${If} ${Errors}
      StrCpy $3 1
    ${Else}
      FileClose $4
    ${EndIf}
  ${EndIf}
!macroend

; An app that started this setup for its own update is still closing for a moment.
Function WaitUntilClosed
  StrCpy $5 4
  ${If} ${Silent}
    StrCpy $5 30
  ${EndIf}
  again:
  ${For} $2 1 $5
    StrCpy $3 0
    !insertmacro Look "zerohead-desktop.exe"
    ; The server program that the app from before carried here. While it runs the folder cannot be moved.
    !insertmacro Look "zerohead.exe"
    ${If} $3 == 0
      Return
    ${EndIf}
    Sleep 500
  ${Next}
  MessageBox MB_RETRYCANCEL|MB_ICONEXCLAMATION "zerohead is open. Quit it from the tray, and then press Retry." /SD IDCANCEL IDRETRY again
  Abort
FunctionEnd

; With /R the app is opened, also the one from before when it stays.
Function OpenApp
  ${GetParameters} $6
  ClearErrors
  ${GetOptions} $6 "/R" $7
  ${IfNot} ${Errors}
    SetOutPath "$PROFILE"
    ; The one from before has the same name.
    ${If} ${FileExists} "${DIR}\zerohead-desktop.exe"
      Exec '"${DIR}\zerohead-desktop.exe"'
    ${EndIf}
  ${EndIf}
FunctionEnd

!macro Fail TEXT
  MessageBox MB_OK|MB_ICONEXCLAMATION "${TEXT}" /SD IDOK
  Call OpenApp
  Abort
!macroend

Function .onInit
  ${GetParameters} $0
  ClearErrors
  ${GetOptions} $0 "/P" $1
  IfErrors +2
  SetSilent silent
FunctionEnd

Section
  SetRegView 64
  ${GetParameters} $0
  ClearErrors
  ${GetOptions} $0 "/STAGE" $1
  ${IfNot} ${Errors}
    ; Only extract, into the updater's fresh temporary directory. Ignore /D in both modes.
    StrCpy $8 ""
    StrCpy $INSTDIR "$EXEDIR\new"
    ${If} ${FileExists} "$INSTDIR\*.*"
      Abort
    ${EndIf}
  ${Else}
    StrCpy $8 "setup"
    Call WaitUntilClosed
    StrCpy $INSTDIR "${WORK}\new"
    SetOutPath "${HELPERS}"
    SetOverwrite try
    File "/oname=${HELPER}" "${IMAGE}\app\resources\zerohead-app-update.exe"
    SetOverwrite on
    nsExec::Exec '"${HELPERS}\${HELPER}" --setup-begin'
    Pop $1
    ${If} $1 != 0
      !insertmacro Fail "zerohead could not be installed, and nothing was changed. Restart the computer and try again."
    ${EndIf}
  ${EndIf}

  ClearErrors
  SetOutPath "$INSTDIR"
  File /r "${IMAGE}\*"
  WriteUninstaller "$INSTDIR\uninstall.exe"
  ${If} ${Errors}
    ${If} $8 == ""
      Abort
    ${EndIf}
    !insertmacro Fail "zerohead could not be unpacked, and nothing was changed. Look whether the disk is full."
  ${EndIf}

  ${If} $8 != ""
    DetailPrint "Looking whether the new version opens on this computer"
    ; This setup must not stand in the folder that is moved.
    SetOutPath "$PROFILE"
    nsExec::Exec '"${HELPERS}\${HELPER}" --setup ${VERSION}'
    Pop $1
    StrCpy $INSTDIR "${DIR}"
    ${If} $1 == 2
      !insertmacro Fail "This version of zerohead does not open on this computer, so nothing was changed."
    ${ElseIf} $1 != 0
      !insertmacro Fail "zerohead could not be put in its place, so nothing was changed. Close what you opened from zerohead, and try again."
    ${EndIf}
    !insertmacro Register
    Call OpenApp
  ${EndIf}
SectionEnd

; `rd` takes a link away and leaves what it points to alone, which NSIS does not promise.
!macro RemoveFolder PATH
  ClearErrors
  ${GetFileAttributes} "${PATH}" "REPARSE_POINT" $2
  ${If} ${Errors}
    ; Not there.
  ${ElseIf} $2 == 1
    RMDir "${PATH}"
  ${Else}
    nsExec::Exec '"$SYSDIR\cmd.exe" /d /c rd /s /q "${PATH}"'
    Pop $2
  ${EndIf}
!macroend

Section Uninstall
  SetRegView 64
  StrCmp $INSTDIR "${DIR}" +2
  Abort
  ${GetParameters} $0
  ClearErrors
  ${GetOptions} $0 "/REGISTER" $1
  ${IfNot} ${Errors}
    !insertmacro Register
    Return
  ${EndIf}
  ClearErrors
  ${GetOptions} $0 "/UPDATE" $1
  ${If} ${Errors}
    ClearErrors
    ${If} ${Silent}
      ; The companies stay. When the program is gone there is nobody left to ask.
      ExecWait '"$INSTDIR\app\resources\zerohead.exe" service uninstall --from-app --json' $1
      ${IfNot} ${Errors}
      ${AndIf} $1 != 0
        Abort
      ${EndIf}
    ${Else}
      ExecWait '"${EXE}" --remove' $1
      ${If} ${Errors}
        StrCpy $1 "not started"
      ${EndIf}
      ; RemoveCall.kt: 0 is "removed" and 3 is "Keep it". Any other comes from an app that does not work.
      ${If} $1 == 3
        Abort
      ${ElseIf} $1 != 0
        MessageBox MB_YESNO|MB_ICONEXCLAMATION "zerohead does not open any more, so it cannot ask you what to keep.$\r$\n$\r$\nRemove the app all the same? Your companies and their files stay on this computer." IDYES +2
        Abort
        nsExec::Exec '"$INSTDIR\app\resources\zerohead.exe" service uninstall --from-app --json'
        Pop $1
      ${EndIf}
    ${EndIf}
    ; Downloads and what an update left beside the app. The helper only works from its own folder.
    SetOutPath "${HELPERS}"
    nsExec::Exec '"$INSTDIR\app\resources\zerohead-app-update.exe" --clean "$INSTDIR" all'
    Pop $1
    SetOutPath "$PROFILE"
    ; An app that answered the question itself is still closing for a moment.
    ${For} $2 1 20
      Delete "${EXE}"
      ${IfNot} ${FileExists} "${EXE}"
        ${Break}
      ${EndIf}
      Sleep 500
    ${Next}
    ${If} ${FileExists} "${EXE}"
      MessageBox MB_OK "Quit zerohead from the tray and try again." /SD IDOK
      Abort
    ${EndIf}
    ; Or the next login would bring back the app that an update moved away.
    DeleteRegValue HKCU "${ONCE}" "zerohead-repair"
    DeleteRegValue HKCU "Software\Microsoft\Windows\CurrentVersion\Run" "zerohead"
    DeleteRegKey HKCU "${LINK}"
    DeleteRegKey HKCU "${KEY}"
    DeleteRegKey HKCU "Software\zerohead\zerohead"
    DeleteRegKey /ifempty HKCU "Software\zerohead"
    Delete "$SMPROGRAMS\zerohead.lnk"
    Delete "$DESKTOP\zerohead.lnk"
    Delete "${HELPERS}\*-zerohead-app-update.exe"
    ; What the app of before kept for itself. zerohead's own data is in another folder.
    !insertmacro RemoveFolder "$LOCALAPPDATA\app.zerohead.desktop"
    !insertmacro RemoveFolder "$APPDATA\app.zerohead.desktop"
  ${EndIf}
  SetOutPath "$PROFILE"
  Delete "${EXE}"
  !insertmacro RemoveFolder "$INSTDIR\app"
  !insertmacro RemoveFolder "$INSTDIR\runtime"
  Delete "$INSTDIR\uninstall.exe"
  RMDir "$INSTDIR"
SectionEnd
