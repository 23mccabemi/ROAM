# First run by hand: name, a new group, skip the radio, then the main screens.
tap '^Name$'; adb shell input text Michael; adb shell input keyevent 111; sleep 1; tap '^Continue$'; shot group
tap 'Start a new group'; tap '^Group name$'; adb shell input text Ridge; adb shell input keyevent 111; sleep 1; shot group-name; tap '^Start group$'; sleep 2; shot radio
tap 'Set up later'; sleep 10; shot map
tap 'Allow location' && { shot location-prompt; tap 'While using the app'; sleep 5; shot map-located; }
tap '^Not now$'
tap 'Map type' && { shot map-type; tap '^Satellite$'; sleep 8; shot satellite; tap 'Map type'; tap '^Streets$'; sleep 5; }
tap '^Add place$|Add a place' && { shot mark; tap '^Name$'; adb shell input text Camp; adb shell input keyevent 111; sleep 1; tap 'Share with the group'; sleep 2; shot after-mark; }
tap '^Chat$' && { sleep 1; shot chat; tap 'Ridge' && sleep 1; tap '^Message$' && { adb shell input text hello; sleep 1; tap '^Send'; sleep 1; shot sent; }; adb shell input keyevent 111; adb shell input keyevent 4; sleep 1; }
restart() { adb shell am force-stop com.michael.roam.debug; adb shell am start -W -n com.michael.roam.debug/com.michael.roam.MainActivity > /dev/null; sleep 6; }
restart
tap '^Settings$' && { sleep 1; shot settings; tap '^Offline maps' && { sleep 3; shot offline; tap 'Save a map area' && { sleep 8; tap '^My location$'; sleep 6; shot save-area
  tap '^Save this area$' && { shot name-area; tap '^Save$'; sleep 75; shot saved-area; }; }; }; }
# No internet at all: the saved area has to draw.
adb shell cmd connectivity airplane-mode enable; sleep 3; restart; sleep 4; shot airplane-map
adb shell cmd connectivity airplane-mode disable; sleep 5
# An SOS with no radio has to start, wait loudly and survive a restart.
tap '^SOS$' && { shot sos; tap 'Send without holding' && { sleep 1; shot sos-confirm; tap '^Send( SOS)?$'; sleep 2; shot sos-on; restart; shot sos-after-restart; tap '^Open$'; sleep 1; adb shell dumpsys notification --noredact | grep -A3 'pkg=com.michael.roam' | grep -iE 'android.title|channel' > smoke/notifications.txt; tap "^I.m safe$"; sleep 1; tap "^I.m safe$"; sleep 1; shot sos-safe; }; }
adb shell am start -n com.michael.roam.debug/com.michael.roam.MainActivity --es open radio; sleep 3; shot open-radio
adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 1; sleep 4; shot landscape; adb shell settings put system user_rotation 0; sleep 2
# Practice mode: enter, look around, check that SOS explains itself, leave.
restart
tap '^Settings$' && { adb shell input swipe 500 1800 500 700 300; sleep 1; tap '^Separation alert' && { shot apart; adb shell input keyevent 4; sleep 1; }; tap '^Range log' && { tap '^Keep a log$'; shot range; adb shell input keyevent 4; sleep 1; }
  tap '^Practice mode' && { tap '^Start$'; sleep 8; shot practice; tap '^Practice group$'; tap '^Everyone OK'; tap '^Ask everyone$'; sleep 14; shot practice-check-in; tap '^Done$'; adb shell input keyevent 4; sleep 1; tap 'Dev, last heard'; sleep 2; shot practice-card; tap '^Find$'; sleep 6; shot practice-find; adb shell input keyevent 4; sleep 1; tap '^Close$'; tap 'Wren, last heard'; sleep 2; tap '^Find$'; sleep 5; shot practice-close; tap '^Light up their phone$'; sleep 6; shot practice-lit; tap '^Found them$'; adb shell input keyevent 4; sleep 1; tap '^Close$'; tap '^SOS$'; sleep 1; shot practice-sos; tap '^Leave practice$'; sleep 6; shot practice-left; }; }
