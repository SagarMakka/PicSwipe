# PicSwipe 3.0

Personal, offline gallery and file review for Android 11 and newer. English and Hindi. The app ID is `in.picswipe.studio`. This standalone APK uses a different certificate and app ID from PicSwipe 2. The two apps can stay installed, with separate preferences and permissions. They can see the same shared files.

## शुरुआत

- फ़ोटो या वीडियो के लिए Android में मीडिया की अनुमति दें। केवल चुनी हुई फ़ाइलों का एक्सेस देने पर सूची सीमित रहेगी।
- Android 12 और नए वर्ज़न में **Quick Trash** के लिए मीडिया मैनेजमेंट चालू कर सकते हैं। इससे फ़ाइलों को बदलने और हटाने की विशेष अनुमति मिलती है। फ़ोटो और वीडियो के लिए ऐप Android के ट्रैश और रिस्टोर अनुरोध इस्तेमाल करता है। बिना इस अनुमति के बैच मोड कई फ़ाइलों की एक साथ पुष्टि कराता है।
- **दस्तावेज़** टैब में चाहें तो **All files access** दें। इससे ऐप को साझा स्टोरेज की फ़ाइलें पढ़ने और बदलने की व्यापक अनुमति मिलती है। दस्तावेज़ न देखने हों तो इसे बंद रख सकते हैं। फोन की सेटिंग्स में Special app access से अनुमतियाँ हटा सकते हैं।
- दाएँ स्वाइप पर फ़ाइल रहती है। बाएँ स्वाइप पर दस्तावेज़ ऐप के फ़ाइल ट्रैश में जाता है। बीच का तीर पिछला फ़ैसला बदलता है। दस्तावेज़ टैब में ऊपर ट्रैश बटन से फ़ाइलें वापस ला सकते हैं।

## Documents

The app scans visible shared folders on primary storage, including Downloads and Documents. It skips links, hidden folders and private Android data. It does not show cloud-only documents, SD cards or another profile. Supported previews include PDF pages, workbook samples from XLSX/XLSM and common BIFF8 XLS files, CSV, TSV, ODS, DOCX, ODT, PPTX, TXT, MD, JSON and LOG. Use the arrows for PDF pages, XLS/XLSX sheets or slides. Pinch to inspect. The first document loads automatically and the next appears after each choice.

PDFs use Android PdfRenderer. Office previews are bounded samples of text or cell values, with up to 25 visible rows and 7 columns. Complex formatting, embedded images, formulas without cached values, some old workbooks, protected files and very large XML parts may be missing or unsupported. The app does not run macros or follow remote links. If previewing fails, use Keep to skip.

Document trash is a hidden **.PicSwipeTrash** directory inside the original parent folder. It is separate from Android media trash, with no automatic expiry. It still occupies disk space. Restore documents before uninstalling or moving the parent folder. Another option is a file manager with hidden files enabled. An existing same-name file blocks the restore. Never delete these hidden directories unless you intend to discard their contents.

## वीडियो छोटे करना

1. **वीडियो → वीडियो का साइज़ घटाएँ** खोलें। बड़े या छोटे वीडियो पहले दिखाएँ और न्यूनतम साइज़ चुनें। चुनने के लिए वीडियो की लाइन पर टैप करें। फ़िल्टर बदलने पर पहले से चुने वीडियो भी बैच में रहेंगे।
2. **Lossless** में वीडियो और ऑडियो को दोबारा एन्कोड नहीं किया जाता। ऐप MP4 में पैक करके दोनों की सैंपल बाइट जाँचता है। कई वीडियो में इससे कोई बचत नहीं होती। **High Quality** मूल रेज़ोल्यूशन पर HEVC या AVC का इस्तेमाल करता है। इसमें थोड़ी गुणवत्ता घट सकती है।
3. फ़ाइल छोटी होने और जाँच पास होने पर ही **Movies/PicSwipe** में कॉपी दिखती है। ऑडियो सीधे कॉपी होता है। फ़ाइल का मेटाडेटा बदल सकता है। अतिरिक्त ट्रैक, कुछ HDR या असमर्थित फ़ॉर्मैट छोड़ दिए जाते हैं। खाली जगह के लिए ऐप मौजूदा वीडियो के साइज़ और लगभग 48 MB का हिसाब रखता है।
4. **नतीजे → कॉपी देखें** में वीडियो और आवाज़ जाँच लें। चाहें तो अलग से पुष्टि करके मूल वीडियो Android ट्रैश में भेजें। ऐप अपने आप मूल वीडियो नहीं हटाता। ट्रैश में रखी फ़ाइलें भी जगह लेती हैं। ऐप में दिखने वाली बचत कॉपी और मूल वीडियो के साइज़ का अंतर है। मूल और कॉपी दोनों रखने पर फोन में खाली जगह घटेगी।

## Background behavior

The video batch runs sequentially in a foreground service with progress and pause controls. Allow notifications to see it outside the app. Minimize normally with Home. Review playback pauses in the background. The app retains the gallery position, document cursor, video choices, sort filters and latest batch queue. Return from Recents to continue. If Android stops a worker or you pause, completed items remain available and an interrupted item restarts from its beginning. An explicit force-stop, reboot, permissions change, low battery or vendor restrictions can stop processing. An unconfirmed media review selection is session-only. Recent Android releases can limit background media processing to six hours per 24 hours.

Android references

- https://developer.android.com/develop/background-work/services/fgs/service-types
- https://developer.android.com/training/data-storage/manage-all-files
- https://developer.android.com/training/data-storage/shared/media

## Developer notes

Use JDK 17 or 21, Android SDK Platform 36, Build Tools 35.0.0 and zip. Set ANDROID_HOME. The app has no runtime library dependencies and requests no internet permission. The XML test only uses kxml2 2.3.0 from Maven Central.

```sh
bash tests/run.sh
KXML=/absolute/path/to/kxml2-2.3.0.jar bash tests/files.sh
bash build.sh
```

The script produces out/PicSwipe.apk. Set KEYSTORE and PASSFILE to absolute paths for your own development key and password file. Otherwise it generates a local key in out. Back up that key privately for future builds. This archive excludes private signing credentials. Self-built APKs cannot update a differently signed APK. Use a separate development ID or clean test emulator.

