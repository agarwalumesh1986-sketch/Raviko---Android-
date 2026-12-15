# RAVIKO Server Deployment (Hindi)

## इस बदलाव में क्या तैयार हुआ
- Root Dockerfile: Spring Boot API को Java 17 container में build/run करता है।
- render.yaml: Render पर एक backend service और persistent disk का प्रारंभिक blueprint।
- /api/health: deployment health check के लिए पहले से उपलब्ध endpoint।
- Media directory: `RAVIKO_MEDIA_DIR` के जरिए persistent disk पर upload files रखने की व्यवस्था।

## Render पर शुरू करने के चरण
1. GitHub repository `agarwalumesh1986-sketch/Raviko---Android-` को Render account में जोड़ें।
2. New > Blueprint चुनकर repository connect करें और `render.yaml` deploy करें।
3. Deploy पूरा होने पर Render URL पर `/api/health` खोलें। जवाब में status=ok आना चाहिए।
4. Render service में एक instance ही रखें। इस शुरुआती H2 file database setup को multiple instances या autoscaling के साथ न चलाएँ।
5. Android app में API base URL को Render के HTTPS URL पर सेट करना होगा। APK में URL बदलने/नया APK बनाने का काम अलग से करना होगा।

## महत्वपूर्ण सीमाएँ
- यह शुरुआती single-instance deployment है। H2 file database और media files एक persistent disk पर रहते हैं।
- इसे बड़े public launch, multiple instances, high traffic या critical user data के लिए production-ready न मानें। उसके लिए managed MySQL/PostgreSQL migration, automated backups, database migration scripts और storage service (जैसे S3-compatible object storage) चाहिए।
- Render persistent disk और service के लिए भुगतान वाला plan लग सकता है। कोई account, payment या deployment अपने-आप नहीं किया गया है।
- Google Translation API key, AdMob IDs, payment gateway credentials और admin email अभी उपलब्ध नहीं हैं; इन्हें GitHub code में नहीं डालना है। केवल provider dashboard के environment secrets में डालें।
- Video upload API अभी प्रति फाइल 25 MB की सीमा रखता है। वीडियो का वास्तविक playback/streaming और Android device पर testing deployment के बाद करनी होगी।
- Public launch से पहले authentication/session expiry, rate limiting, moderation, privacy policy, abuse reporting, backups और security review पूरा करना जरूरी है।

## Environment variables
- `PORT`: Render द्वारा दिया गया port (default 8080)
- `DATABASE_URL`: H2 file database URL (Render blueprint में configured)
- `DATABASE_USER`, `DATABASE_PASSWORD`: database credentials
- `RAVIKO_MEDIA_DIR`: uploaded media storage directory
- `raviko.translation-api-key`: optional translation key; इसे deployment environment में सुरक्षित तरीके से configure करें।
- `raviko.admin-email`: optional admin identity; इसे केवल verified admin email से configure करें।
