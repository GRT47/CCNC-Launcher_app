# 헤드유닛 전송 (`BtDestSender`)

메인 스마트폰(Android)에서 지도 앱의 **주소·장소 공유**를 받아 **클래식 블루투스(RFCOMM/SPP)**로 [BT 헤드유닛 (`headunit-app`)](https://github.com/GRT47/CCNC-Launcher_app/tree/headunit-app)에 목적지를 무화면 전송하는 컴패니언 앱입니다.

- **패키지 / 버전:** `com.btbridge.sender` / `v1.1.0` (`versionCode 2`)
- **지원 환경:** Android 10+ (`minSdk 29`, `targetSdk 36`, 실기기 검증: Galaxy S23+ `SM-S916N`)
- **연동 대상:** [`headunit-app` 브랜치](https://github.com/GRT47/CCNC-Launcher_app/tree/headunit-app) (`v3.3.0` 이상, `BtHeadunitDestBridge` 수신 서버 활성 상태)

---

## 주요 기능

1. **무화면(백그라운드) 공유 전송**
   - 네이버지도·카카오맵·구글지도·티맵 등에서 **`공유 → 헤드유닛 전송`**을 누르면 투명·비터치 수신기(`ShareReceiverActivity`)가 화면 전환 없이 바로 전송하고 결과 토스트만 띄웁니다.
   - 블루투스 권한이나 대상 기기 설정이 빠져 있을 때만 설정 화면(`MainActivity`)을 엽니다.

2. **단축 링크·좌표 자동 해석 (`DestParser`)**
   - 모바일 데이터가 켜진 메인폰에서 단축 URL 리다이렉트(최대 6회) 및 메타 태그(`og:title`, 좌표 JSON)를 해석해 정확한 좌표와 장소명을 추출합니다.
   - 지원 형식:
     - **네이버지도:** `naver.me`, `map.naver.com`, `m.place.naver.com`, `nmap://`
     - **카카오맵:** `kko.to`, `map.kakao.com/link/map|to/...`, `place.map.kakao.com`
     - **구글지도:** `maps.app.goo.gl`, `goo.gl/maps`, `!3d!4d`, `@lat,lng`, `?q=`
     - **티맵:** `tmap.life`
     - **직접 입력:** 좌표(`위도, 경도` 및 `경도, 위도` 순서 자동 판별), 일반 장소명·주소 텍스트

3. **수동 입력 및 자동 기기 선택**
   - 앱 아이콘을 직접 열면 붙여넣기·직접 전송 UI를 사용할 수 있습니다.
   - 저장된 대상 기기가 없으면 이름에 `nMirror`가 포함된 페어링 기기를 자동 선택·저장합니다.

---

## 설치 및 사용 방법

### 1. 설치
1. [sender-v1.1.0 릴리스](https://github.com/GRT47/CCNC-Launcher_app/releases/tag/sender-v1.1.0)에서 **`BtDestSender.apk`** 다운로드 후 설치 (`adb install -r BtDestSender.apk` 또는 기기에서 직접 설치)
   - *삼성 One UI에서 설치가 막히면 `설정 → 보안 및 개인정보 보호 → 보안 위험 자동 차단`을 잠시 해제하세요.*
2. 헤드유닛 기기와 메인폰이 **블루투스 페어링**되어 있고, 헤드유닛의 `설정 → 화면 · 지도 → BT 목적지 수신`이 **ON**인지 확인합니다.

### 2. 최초 설정
1. 앱 목록에서 **`헤드유닛 전송`**을 한 번 실행합니다.
2. **근처 기기(블루투스) 권한**을 허용합니다.
3. **대상 헤드유닛** 목록에 헤드유닛 기기(`nMirror` 등)가 선택되어 있는지 확인합니다.

### 3. 사용
- **지도 앱에서 공유 (권장):** 장소 선택 → **`공유` → `헤드유닛 전송`** 탭 → 화면 깜빡임 없이 토스트(`전송 완료: ...`)와 함께 헤드유닛 네이버지도가 목적지로 열립니다.
- **직접 전송:** `헤드유닛 전송` 앱을 열어 장소명·주소·좌표·링크를 입력하거나 붙여넣은 뒤 **`헤드유닛으로 전송`**을 누릅니다.

---

## 통신 프로토콜 (참고)

- **전송 방식:** Classic Bluetooth RFCOMM/SPP (보안 소켓 시도 후 실패 시 비보안 소켓 폴백)
- **서비스 / UUID:** `BtHeadunitDestBridge` / `b7b21d6e-4c1a-4f3b-9e8a-7f3a2c1d0001`
- **요청 (UTF-8 JSON 1줄):** `{"v":1,"name":"서울역","query":"서울역","lat":37.5547,"lng":126.9707}\n` (`lat`/`lng`는 좌표가 있을 때만 포함)
- **응답:** 성공 시 `OK\n` (페어링되지 않은 기기는 헤드유닛에서 `ERR:UNBONDED\n`으로 거부)

---

## 소스에서 직접 빌드 (Gradle 미사용)

### 요구 사항
- Windows PowerShell
- Android SDK (`build-tools;36.0.0`, `platforms;android-36`)
- JDK 11 이상 (`javac`, `keytool`)
- Python 3 (APK `classes.dex` 패키징용)

### 빌드 명령
```powershell
git clone -b sender-app https://github.com/GRT47/CCNC-Launcher_app.git
cd CCNC-Launcher_app
powershell -ExecutionPolicy Bypass -File .\build.ps1
```

빌드 산출물은 `dist\BtDestSender.apk`에 생성되며, 서명 키는 저장소 외부의 `%USERPROFILE%\.android\debug.keystore`를 사용합니다.

### 새 버전 릴리스 (GitHub CLI)
> **중요:** `headunit-app`의 자동 업데이터가 `/releases/latest`를 조회하므로, `sender-app` 릴리스를 올릴 때는 반드시 **`--latest=false`** 옵션을 붙이세요.

```powershell
gh release create sender-v1.1.1 dist\BtDestSender.apk `
  --repo GRT47/CCNC-Launcher_app --target sender-app `
  --title "BtDestSender v1.1.1 (sender-app)" --notes "versionCode: 3`n변경 내용" --latest=false
```

---

## 폴더 구조 (`sender-app`)

```text
sender-app/
├── AndroidManifest.xml
├── res/
│   ├── drawable/ic_launcher.xml
│   └── values/{strings,styles}.xml
└── src/com/btbridge/sender/
    ├── BtSender.java               # Classic BT RFCOMM 전송 클라이언트
    ├── DestParser.java             # 단축 URL·좌표·장소명 파서
    ├── MainActivity.java           # 기기 선택·수동 입력 UI
    └── ShareReceiverActivity.java  # 무화면 ACTION_SEND 공유 수신기
build.ps1                           # 독립 빌드 스크립트 (Gradle 미사용)
```