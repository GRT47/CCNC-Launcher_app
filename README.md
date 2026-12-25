# BT 헤드유닛 (ccNC Launcher App)

루팅된 안드로이드 스마트폰을 현대·기아 **ccNC 스타일 차량용 블루투스 헤드유닛**으로 동작시키는 독립 Magisk 모듈 + 전용 런처 앱입니다.

- **대상 환경:** Android 12+ (`minSdk 31`, `targetSdk 36`), Magisk 루팅 기기 (실기기 검증: Galaxy S20+ 5G `SM-G986N`, Android 16, Magisk `31.1`, `zygisk_lsposed 2.2.3`)
- **메인폰 연동:** Android 전용 — [`sender-app` 브랜치](https://github.com/GRT47/CCNC-Launcher_app/tree/sender-app)의 `BtDestSender` 앱과 연동해 지도 앱에서 공유한 목적지를 블루투스로 수신합니다.

---

## 화면 미리보기

> 실기기(`1920×720 @ 240dpi`, `v3.6.5`) 기준 캡처입니다. *(전화·기기 연결 화면의 개인 연락처 및 기기 이름은 모자이크 처리했습니다.)*

| 홈 메인 (실시간 지도 · 미디어 · 전화) | 홈 2페이지 (핵심 메뉴 6카드) |
| :---: | :---: |
| ![홈 메인](docs/screenshots/01_home.png) | ![홈 2페이지](docs/screenshots/02_home_menu.png) |

| 외부앱 전용 페이지 (6열 그리드) | 미디어 플레이어 |
| :---: | :---: |
| ![외부앱](docs/screenshots/03_external_apps.png) | ![미디어](docs/screenshots/04_media.png) |

| 전화 (다이얼패드 · 최근 통화) | 설정 · 기기 연결 |
| :---: | :---: |
| ![전화](docs/screenshots/05_phone.png) | ![기기 연결](docs/screenshots/06_settings_devices.png) |

| 설정 · 내비게이션 | 설정 · 시스템 · 진단 |
| :---: | :---: |
| ![설정 내비게이션](docs/screenshots/07_settings_nav.png) | ![시스템 진단](docs/screenshots/11_settings_diag.png) |

| 네이버지도 전체화면 ccNC HUD | 내비게이션 상세 설정 (5개 탭) |
| :---: | :---: |
| ![전체화면 HUD](docs/screenshots/08_nav_hud.png) | ![내비 상세 설정](docs/screenshots/12_nav_settings_5tab.png) |

| 목적지 검색 (두벌식 한글 키보드) | 주변 검색 (6×2 그리드) |
| :---: | :---: |
| ![목적지 검색](docs/screenshots/09_nav_search.png) | ![주변 검색](docs/screenshots/10_nav_nearby.png) |

---

## 주요 기능

1. **ccNC 스타일 가로 전용 홈 런처**
   - 홈 화면에 실시간 지도 카드, 시계, 미디어 정보(앨범커버·재생 제어) 표시
   - 우측 스와이프로 페이지 단위 앱 목록 탐색, 기본 홈 런처(`ROLE_HOME`) 및 기본 전화 앱(`ROLE_DIALER`) 지원
   - 앱별 DPI 독립 적용 및 앱 자체 볼륨으로 조절 가능한 터치 효과음(`avn_touch_beep.wav`)

2. **블루투스 미디어·통화 (A2DP Sink / AVRCP CT / HFP Client)**
   - Magisk 모듈(`bt_headunit`)로 `/vendor` 수정 없이 블루투스 헤드유닛 프로파일 활성화
   - **AAC / SBC 코덱 전환**, 앨범커버(AVRCP BIP), 주소록 기반 발신자 이름 표시, 블루투스 기기명 변경
   - 페어링된 메인폰이 근처에서 감지되면 자동 연결 시도

3. **네이버지도 연동 전체화면 ccNC HUD & 하단바 통합**
   - 독립 VirtualDisplay(`BtHeadunitExt`)로 다른 앱 실행 중에도 ccNC 하단바 유지 (겹침/비겹침 모드 선택)
   - 접근성 서비스(`NavBridgeService`) + LSPosed 훅(`NavMapXposedHook`) 연동으로 안전운행·경로안내·경로 제안 화면을 ccNC HUD(TBT 화살표, 차선 안내, 단속 카메라/구간단속 표시)로 재구성
   - **ccNC 4화면 목적지 검색 오버레이**: 두벌식 한글·초성·영문 키보드, 주변 검색(6×2), 결과 목록·도로명 주소, 주유소/LPG 가격순·거리순 패널
   - **ccNC 5탭 `내비게이션` 설정** (`표시 정보 / 경로 안내 / 경고 / 지도 화면 / 편의`) 및 경로 안내 취소 시 안전운행 모드 자동 복귀
   - **ccNC 미디어 플레이어 화면**: 재생 목록(`♪ 1/N`)·앰비언트 배경·샴페인 골드 진행바·슬라이드 오버 제어 드로어
   - **좌측 하단 복구 핸들 숨김 RRO (`sysui-overlay`)**: `nMirrorOS`의 `CarNavigationRestoreHandle0`을 `0dp×0dp`로 비활성화 (`cmd overlay disable --user 0 com.btbridge.systemui.overlay`로 즉시 복구 가능)

4. **무화면 블루투스 목적지 수신 (`BtHeadunitDestBridge`)**
   - 클래식 BT RFCOMM/SPP 서버(UUID `b7b21d6e-4c1a-4f3b-9e8a-7f3a2c1d0001`, **페어링된 기기만 허용**)
   - 메인폰(`sender-app`)의 지도 앱 **`공유 → 헤드유닛 전송`**을 받아 네이버지도 `경로 제안` 또는 `안내 자동 시작` 실행

5. **GitHub Releases 자동 업데이트**
   - `설정 → 진단 · 업데이트` 탭에서 `GRT47/CCNC-Launcher_app` 최신 릴리스 자동 확인(6시간 주기) 및 수동 확인
   - HTTPS GitHub 호스트 제한, `sha256` digest 무결성 검증, 패키지명·버전·서명 키 일치 검증
   - 루트(`su`) 분리 셸로 `pm install -r` 무중단 설치 후 접근성 서비스(`NavBridgeService`) 복구 및 앱 자동 재실행

---

## 브랜치 및 릴리스 구성

| 브랜치 | 내용 | 최신 릴리스 |
| --- | --- | --- |
| **`headunit-app`** (기본) | 헤드유닛 앱(`BtHeadunit.apk`), Magisk 모듈(`bt-headunit-magisk.zip`), RRO 오버레이, Xposed 스텁, 빌드 스크립트 | [headunit-v3.6.5](https://github.com/GRT47/CCNC-Launcher_app/releases/tag/headunit-v3.6.5) |
| **`sender-app`** | 메인폰(S23+)용 무화면 목적지 전송 앱(`BtDestSender.apk`), 독립 빌드 스크립트 | [sender-v1.1.0](https://github.com/GRT47/CCNC-Launcher_app/releases/tag/sender-v1.1.0) |

---

## 설치 방법

### 1. 헤드유닛 기기 (사전 준비)
- Magisk 루팅 완료 (`su` 권한 사용 가능)
- **Zygisk + LSPosed** (네이버지도 순수 지도 표시 C안 및 전체화면 ccNC HUD 사용 시 필수 — 실기기 검증: `zygisk_lsposed 2.2.3 (7982)`)

### 2. Magisk 모듈 설치
1. [headunit-v3.6.5 릴리스](https://github.com/GRT47/CCNC-Launcher_app/releases/tag/headunit-v3.6.5)에서 **`bt-headunit-magisk.zip`** 다운로드
2. **Magisk → 모듈 → 저장소에서 설치**로 ZIP 플래싱 후 재부팅
   - A2DP Sink, AVRCP Controller, HFP Client, PBAP/MAP Client, Car/Hands-free CoD, AutoFocus RRO, SystemUI 복구 핸들 숨김 RRO, HFP 오디오 라우팅이 적용됩니다.

### 3. 헤드유닛 앱 설치 및 초기 설정
1. 같은 릴리스에서 **`BtHeadunit.apk`** 다운로드 후 설치 (`adb install -r BtHeadunit.apk` 또는 기기에서 직접 설치)
2. 앱 실행 후 요청하는 블루투스·통화·연락처·위치·알림 권한 허용
3. **Magisk 앱**에서 `BT 헤드유닛`의 루트(`su`) 권한 허용
4. **기본 홈 런처 / 기본 전화 앱 지정:** `설정 → 시스템 · 진단`의 `기본 홈 런처`, `기본 전화앱` 버튼 사용 (`SystemUI 재시작` 버튼 포함)
5. **접근성 서비스 활성화** (네이버지도 하단바 통합·HUD 연동용):
   - `설정 → 접근성 → 설치된 앱 → BT 헤드유닛 지도 브릿지` 켜기
   - 또는 ADB:
     ```bash
     adb shell settings put secure enabled_accessibility_services com.btbridge.headunit/com.btbridge.headunit.NavBridgeService
     adb shell settings put secure accessibility_enabled 1
     ```
     *(다른 접근성 서비스를 이미 쓰는 경우 기존 값 뒤에 `:`로 이어서 추가하세요.)*
6. **LSPosed 모듈 활성화 및 Scope 지정** (자세한 절차는 아래 **LSPosed 설치 및 연동 설정** 참고)
7. *(다른 앱 위 하단바 겹침 모드 사용 시)* `다른 앱 위에 표시` 권한 허용

### LSPosed 설치 및 연동 설정

`BT 헤드유닛` 앱은 Xposed 모듈(`com.btbridge.headunit.NavMapXposedHook`)을 내장하고 있습니다. **홈 화면 순수 지도 표시(C안)**와 **전체화면 ccNC HUD**(네이버지도 자체 UI 숨김 및 실시간 TBT·차선·단속 카메라/구간단속 데이터 추출)를 사용하려면 LSPosed가 필요합니다.

> LSPosed가 없어도 기본 런처, 블루투스 미디어/통화, 목적지 수신, 자동 업데이트, 접근성 기반 하단바 통합은 정상 동작합니다. (홈 지도는 A안 또는 전체 UI 모드로 사용)

#### 1) Zygisk 및 LSPosed 설치
1. **Magisk 앱 → 설정(우상단 톱니바퀴) → `Zygisk` 활성화** 후 재부팅
2. 호환되는 **LSPosed (Zygisk)** 모듈 ZIP을 받아 **Magisk → 모듈 → 저장소에서 설치** 후 재부팅
   - 실기기 검증 환경: `zygisk_lsposed 2.2.3 (7982)` / Android 16 / Magisk `31.1`
   - Android 15·16 등 최신 OS에서는 구버전 공식 LSPosed 대신 호환 포크 버전을 사용해야 할 수 있습니다.
3. 재부팅 후 LSPosed 관리자에서 **활성(Activated)** 상태를 확인합니다.

#### 2) 모듈 활성화 및 Scope 설정
1. LSPosed 관리자 → **모듈** → **`BT 헤드유닛`** 선택 → **모듈 활성화** ON
2. 적용 대상(**Scope**) 목록에서 **`네이버지도` (`com.nhn.android.nmap`)** 체크 (`headunit-app/res/values/arrays.xml`에 기본 등록됨)
3. 네이버지도를 강제 종료 후 다시 실행합니다.
   ```bash
   adb shell am force-stop com.nhn.android.nmap
   ```
4. `BT 헤드유닛` 앱의 **`설정 → 내비게이션`**에서 아래 옵션을 설정합니다.
   - 홈 지도 표시 모드: **C안 (LSPosed)**
   - 전체화면 HUD: **전체화면 ccNC HUD ON**

#### 3) 적용되지 않을 때 체크리스트
- Magisk `Zygisk` 활성화 및 LSPosed **활성(Activated)** 상태 확인
- LSPosed `BT 헤드유닛` 모듈 Scope에 **`com.nhn.android.nmap`** 체크 여부 확인
- APK 수동 업데이트 후에는 `네이버지도`를 반드시 **강제 종료 후 재실행**해야 갱신된 훅이 반영됩니다. *(앱 내 자동 업데이트는 설치 직후 자동으로 `am force-stop com.nhn.android.nmap`을 실행합니다.)*
- 훅은 헤드유닛의 **VirtualDisplay(`BtHeadunitNav` / `BtHeadunitExt`)** 내부에서 열린 네이버지도에만 적용되며, 일반 실행한 네이버지도 화면에는 영향을 주지 않습니다.

### 4. 메인폰(Android) 목적지 전송 앱 설치 (선택)
1. [sender-v1.1.0 릴리스](https://github.com/GRT47/CCNC-Launcher_app/releases/tag/sender-v1.1.0)에서 **`BtDestSender.apk`** 다운로드·설치
2. `헤드유닛 전송` 앱을 한 번 열어 **근처 기기(블루투스) 권한 허용** 및 페어링된 헤드유닛(`nMirror` 등) 선택 확인
3. 이후 네이버지도·카카오맵·구글지도·티맵 등에서 **`공유 → 헤드유닛 전송`**을 누르면 앱 화면이 뜨지 않고 백그라운드로 즉시 전송됩니다.
   - 헤드유닛 `설정 → 내비게이션 → BT 목적지 수신 (메인폰 연동)`에서 수신 ON/OFF 및 `경로 제안` / `안내 자동 시작` 모드를 전환할 수 있습니다.

---

## 자동 업데이트 및 참고 사항

- **자동 확인:** 앱 실행 시 마지막 확인으로부터 6시간이 지났으면 GitHub API를 조회하며, 새 버전 발견 시 알림 팝업을 표시합니다.
- **자동 설치:** `설정 → 시스템 · 진단 → 자동 설치 ON`을 켜면 확인 즉시 백그라운드에서 다운로드·검증·설치합니다. (기본값은 주행 중 예기치 않은 재시작 방지를 위해 `OFF`)
- **서명 키 주의:** 기존에 설치된 앱과 **동일한 keystore**로 서명된 APK만 자동 업데이트됩니다.
- **설치 로그 확인:** 루트 자동 설치 결과는 `/data/local/tmp/bt_headunit_update.log`에 기록됩니다.

---

## 소스에서 직접 빌드 (Gradle 미사용)

### 요구 사항
- Windows PowerShell
- Android SDK (`build-tools;36.0.0`, `platforms;android-36`)
- JDK 11 이상 (`javac`, `jar`, `keytool`)
- Python 3 (APK `classes.dex` 패키징 및 Magisk ZIP 생성용)

### 빌드 명령
```powershell
git clone -b headunit-app https://github.com/GRT47/CCNC-Launcher_app.git
cd CCNC-Launcher_app
powershell -ExecutionPolicy Bypass -File .\build.ps1
```

빌드가 완료되면 `dist\` 폴더에 다음 파일이 생성됩니다.
- `dist\BtHeadunit.apk`
- `dist\bt-headunit-magisk.zip`
- *(선택: `sender-app\` 디렉터리가 함께 있을 때만)* `dist\BtDestSender.apk`

> 서명 키는 저장소 외부의 `%USERPROFILE%\.android\debug.keystore`를 자동으로 사용합니다.

### 새 버전 릴리스 (GitHub CLI)
`headunit-app/AndroidManifest.xml`의 `versionCode`·`versionName`을 올리고 빌드한 뒤 아래처럼 발행합니다.
```powershell
gh release create headunit-v3.4.1 dist\BtHeadunit.apk dist\bt-headunit-magisk.zip `
  --repo GRT47/CCNC-Launcher_app --target headunit-app `
  --title "BtHeadunit v3.4.1 (headunit-app)" --notes "versionCode: 50`n변경 내용" --latest
```
> 현재 헤드유닛 업데이터는 `/releases/latest`를 조회하므로, `sender-app` 릴리스를 올릴 때는 `--latest=false` 옵션을 붙이세요.

---

## 폴더 구조 (`headunit-app`)

```text
headunit-app/    # 헤드유닛 런처 앱 소스·리소스·Xposed 진입점
magisk-module/   # bt_headunit Magisk 모듈 스크립트 및 HFP 오디오 라우팅 설정
overlay/         # A2DP AutoFocus RRO 오버레이 소스
sysui-overlay/   # CarNavigationRestoreHandle0 숨김 SystemUI RRO 오버레이 소스
xposed-stub/     # 컴파일 전용 Xposed API 스텁 (DEX 미포함)
touch_beep/      # 터치 효과음 원본 WAV
build.ps1        # Gradle 미사용 원클릭 빌드 스크립트
```
