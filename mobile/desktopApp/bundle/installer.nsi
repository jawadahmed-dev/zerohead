; Keep the HKCU entry and directory of the 0.41.0 installer.
;
; The app that is there is not touched until the new one is unpacked beside it and has opened there.
; Then zerohead-app-update moves the one away and the other in (`windows_step` in
; crates/update/desktop/main.rs). Whenever the computer is switched off, it has an app that starts, or
; its next login (RunOnce) or the next setup repairs it.
;
; It ends with 0, or with 4 when there is no room on the disk, which the updater asks for (`NO_ROOM` in
; crates/update/src/desktop.rs), 5 when another setup runs or 6 when an update still runs.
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
; A helper of this very version may be running from the app's own copy.
!define HELPER "zerohead-setup.exe"
!define KEY "Software\Microsoft\Windows\CurrentVersion\Uninstall\zerohead"
!define LINK "Software\Classes\zerohead"
!define ONCE "Software\Microsoft\Windows\CurrentVersion\RunOnce"
Name "zerohead"
OutFile "${OUTPUT}"
InstallDir "${DIR}"
Icon "..\icons\icon.ico"
Var Lock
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
  !insertmacro ForgetRepair
!macroend

; An earlier version wrote it without the mark that has Windows keep it until it has run.
!macro ForgetRepair
  DeleteRegValue HKCU "${ONCE}" "!zerohead-repair"
  DeleteRegValue HKCU "${ONCE}" "zerohead-repair"
!macroend

; This file is held open until the setup ends, however it ends. So a second setup sees that one is running,
; and the app that is opened meanwhile leaves alone what is being unpacked (`setup_runs` in
; crates/update/desktop/main.rs), which looks at the file for a moment itself.
!macro OneAtATime UN
Function ${UN}OneAtATime
  CreateDirectory "${HELPERS}"
  ${For} $2 1 10
    ClearErrors
    FileOpen $Lock "${HELPERS}\setup.lock" a
    ${IfNot} ${Errors}
      Return
    ${EndIf}
    Sleep 100
  ${Next}
  MessageBox MB_OK|MB_ICONINFORMATION "zerohead is being installed already. Wait until that is finished, which takes a minute or two." /SD IDOK
  SetErrorLevel 5
  Abort
FunctionEnd
!macroend
!insertmacro OneAtATime ""
!insertmacro OneAtATime "un."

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
    !insertmacro Look "zerohead-page.exe"
    ; The server program that the app from before carried here. While it runs the folder cannot be moved.
    !insertmacro Look "zerohead.exe"
    ${If} $3 == 0
      Return
    ${EndIf}
    Sleep 500
  ${Next}
  MessageBox MB_RETRYCANCEL|MB_ICONEXCLAMATION "zerohead is open. Quit it from the tray, and then press Retry." /SD IDCANCEL IDRETRY again
  Call Undo
  Abort
FunctionEnd

; Nothing of a setup that failed stays beside the app. It must not stand in the folder that goes.
Function Undo
  ; Never undo an earlier setup (or wait for its lock again) if we did not even begin.
  ${If} $8 != "setup"
    Return
  ${EndIf}
  StrCpy $8 ""
  SetOutPath "$PROFILE"
  ${If} ${FileExists} "${HELPERS}\${HELPER}"
    nsExec::Exec '"${HELPERS}\${HELPER}" --setup-undo'
    Pop $9
  ${EndIf}
FunctionEnd

; Also when a file could not be written, which ends the setup without another word of this script.
Function .onInstFailed
  ${If} $8 != ""
    Call Undo
  ${EndIf}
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
  Call Undo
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
  ClearErrors
  ${GetOptions} $0 "/STAGE" $1
  ${If} ${Errors}
    Call OneAtATime
  ${EndIf}
FunctionEnd

Section "" APP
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
    StrCpy $8 ""
    Call WaitUntilClosed
    StrCpy $INSTDIR "${WORK}\new"
    SetOutPath "${HELPERS}"
    File "/oname=${HELPER}" "${IMAGE}\app\resources\zerohead-app-update.exe"
    nsExec::Exec '"${HELPERS}\${HELPER}" --setup-begin'
    Pop $1
    ${If} $1 == 6
      SetErrorLevel 6
      !insertmacro Fail "zerohead is still updating. Quit it from the tray, wait for the download to finish and try again."
    ${ElseIf} $1 == 7
      !insertmacro Fail "Another file is in the way. Check ${DIR} and ${WORK} for files of your own. Move them somewhere safe and try again."
    ${ElseIf} $1 != 0
      !insertmacro Fail "zerohead could not be installed, and nothing was changed. Restart the computer and try again."
    ${EndIf}
    StrCpy $8 "setup"
  ${EndIf}

  ; A disk that fills up while it unpacks would leave the person nothing to work with either.
  SectionGetSize ${APP} $1
  IntOp $1 $1 / 1024
  IntOp $1 $1 + 50
  ${GetRoot} "$INSTDIR" $2
  ClearErrors
  ${DriveSpace} "$2\" "/D=F /S=M" $3
  ${IfNot} ${Errors}
  ${AndIf} $3 < $1
    SetErrorLevel 4
    ${If} $8 == ""
      Abort
    ${EndIf}
    !insertmacro Fail "There is not enough room on the disk, and nothing was changed. zerohead needs $1 MB to install. Make some room and try again."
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
    ; The app can have been opened while this unpacked.
    Call WaitUntilClosed
    nsExec::Exec '"${HELPERS}\${HELPER}" --setup ${VERSION}'
    Pop $1
    StrCpy $INSTDIR "${DIR}"
    ${If} $1 == 6
      StrCpy $8 ""
      SetErrorLevel 6
      !insertmacro Fail "zerohead is still updating. Quit it from the tray, wait for the download to finish and try again."
    ${ElseIf} $1 == 2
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

; Takes the service of zerohead away, and with it the agents that run. The companies stay. $1 is 0 when no
; agent goes on without the app.
Function un.StopZerohead
  nsExec::Exec '"$INSTDIR\app\resources\zerohead.exe" service uninstall --from-app --json'
  Pop $1
  ${If} $1 == "error"
    ; That program is gone from the app. The one that the service runs can do it as well, but for its own file.
    StrCpy $1 0
    ${If} ${FileExists} "$LOCALAPPDATA\Programs\zerohead\zerohead.exe"
      nsExec::Exec '"$LOCALAPPDATA\Programs\zerohead\zerohead.exe" service uninstall --json'
      Pop $1
      ${If} $1 == 0
        Delete "$LOCALAPPDATA\Programs\zerohead\zerohead.exe"
        RMDir "$LOCALAPPDATA\Programs\zerohead"
      ${EndIf}
    ${EndIf}
  ${EndIf}
FunctionEnd

; Hold setup.lock through removal. The last word tells the bundled helper it works for the
; uninstaller holding that lock. A busy updater must finish before we take its files away.
Function un.CleanUpdates
  SetOutPath "${HELPERS}"
  ${If} ${FileExists} "$INSTDIR\app\resources\zerohead-app-update.exe"
    nsExec::Exec '"$INSTDIR\app\resources\zerohead-app-update.exe" --clean "$INSTDIR" all uninstall'
    Pop $1
    ${If} $1 == 6
      MessageBox MB_OK|MB_ICONEXCLAMATION "zerohead is still updating. Quit it from the tray, wait for the download to finish and uninstall it again." /SD IDOK
      SetErrorLevel 6
      Abort
    ${ElseIf} $1 != 0
      MessageBox MB_OK|MB_ICONEXCLAMATION "zerohead could not remove its update. Restart the computer and uninstall zerohead again." /SD IDOK
      Abort
    ${EndIf}
  ${EndIf}
  SetOutPath "$PROFILE"
FunctionEnd

Section Uninstall
  SetRegView 64
  StrCmp $INSTDIR "${DIR}" +2
  Abort
  ; A link in place of the whole installation would make even a named file somebody else's.
  ClearErrors
  ${GetFileAttributes} "$INSTDIR" "REPARSE_POINT" $2
  ${If} ${Errors}
  ${OrIf} $2 == 1
    MessageBox MB_OK|MB_ICONEXCLAMATION "zerohead could not find its own folder. Install the app again before you remove it." /SD IDOK
    Abort
  ${EndIf}
  ${GetParameters} $0
  ClearErrors
  ${GetOptions} $0 "/REGISTER" $1
  ${IfNot} ${Errors}
    !insertmacro Register
    Return
  ${EndIf}
  Call un.OneAtATime
  ClearErrors
  ${GetOptions} $0 "/UPDATE" $1
  ${If} ${Errors}
    ClearErrors
    ${If} ${Silent}
      Call un.CleanUpdates
      Call un.StopZerohead
      ${If} $1 != 0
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
        Call un.StopZerohead
        ${If} $1 != 0
          MessageBox MB_OK|MB_ICONEXCLAMATION "zerohead could not be stopped, so the app stays. Your agents would go on working without it, and you could not see them. Restart the computer and uninstall zerohead again." /SD IDOK
          Abort
        ${EndIf}
      ${EndIf}
      Call un.CleanUpdates
    ${EndIf}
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
    !insertmacro ForgetRepair
    DeleteRegValue HKCU "Software\Microsoft\Windows\CurrentVersion\Run" "zerohead"
    DeleteRegKey HKCU "${LINK}"
    DeleteRegKey HKCU "${KEY}"
    DeleteRegKey HKCU "Software\zerohead\zerohead"
    DeleteRegKey /ifempty HKCU "Software\zerohead"
    Delete "$SMPROGRAMS\zerohead.lnk"
    Delete "$DESKTOP\zerohead.lnk"
    Delete "${HELPERS}\${HELPER}"
    Delete "${HELPERS}\app-update.failed"
    Delete "${HELPERS}\app-update.folders"
    Delete "${HELPERS}\app-update.loader"
    Delete "${HELPERS}\app-update.lock"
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
  FileClose $Lock
  Delete "${HELPERS}\setup.lock"
SectionEnd
