# First run by hand: name, a new group, skip the radio, then the main screens.
tap '^Name$'; adb shell input text Michael; adb shell input keyevent 111; sleep 1; tap '^Continue$'; shot group
tap 'Start a new group'; tap '^Group name$'; adb shell input text Ridge; adb shell input keyevent 111; sleep 1; shot group-name; tap '^Start group$'; sleep 2; shot radio
tap 'Set up later'; sleep 10; shot map
tap 'Allow location' && { shot location-prompt; tap 'While using the app'; sleep 5; shot map-located; }
tap '^Not now$'
tap 'Map type' && { shot map-type; tap '^Streets$'; sleep 8; shot streets; }
tap 'Mark a place' && { shot mark; tap '^Name$'; adb shell input text Camp; adb shell input keyevent 111; sleep 1; tap 'Share with the group'; sleep 2; shot after-mark; }
tap '^Messages$|new message' && { sleep 1; shot messages; tap 'Message the group' && { adb shell input text hello; sleep 1; tap '^Send'; sleep 1; shot sent; }; adb shell input keyevent 111; adb shell input keyevent 4; sleep 1; }
adb shell input keyevent 4; sleep 1
tap '^Settings$' && { sleep 1; shot settings; tap 'offline' && { sleep 3; shot offline; tap 'Save a map area' && { sleep 6; shot save-area; }; }; }
adb shell am start -n com.michael.roam.debug/com.michael.roam.MainActivity --es open radio; sleep 3; shot open-radio
adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 1; sleep 4; shot landscape; adb shell settings put system user_rotation 0; sleep 2
