; "Open with" in Windows lists Still Music for songs. It never makes itself the program that opens them:
; that stays the person's choice.
!macro stillOpensWith EXT
  WriteRegStr SHELL_CONTEXT "Software\Classes\Applications\${APP_EXECUTABLE_FILENAME}\SupportedTypes" "${EXT}" ""
!macroend

!macro customInstall
  WriteRegStr SHELL_CONTEXT "Software\Classes\Applications\${APP_EXECUTABLE_FILENAME}" "FriendlyAppName" "Still Music"
  WriteRegStr SHELL_CONTEXT "Software\Classes\Applications\${APP_EXECUTABLE_FILENAME}\shell\open\command" "" '"$INSTDIR\${APP_EXECUTABLE_FILENAME}" "%1"'
  !insertmacro stillOpensWith ".mp3"
  !insertmacro stillOpensWith ".flac"
  !insertmacro stillOpensWith ".wav"
  !insertmacro stillOpensWith ".m4a"
  !insertmacro stillOpensWith ".aac"
  !insertmacro stillOpensWith ".ogg"
  !insertmacro stillOpensWith ".opus"
  !insertmacro stillOpensWith ".aiff"
!macroend

!macro customUnInstall
  DeleteRegKey SHELL_CONTEXT "Software\Classes\Applications\${APP_EXECUTABLE_FILENAME}"
!macroend
