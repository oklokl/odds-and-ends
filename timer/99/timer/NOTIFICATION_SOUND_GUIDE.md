# 내일 타이머 — 내장 알림음 추가 및 관리 가이드

> **목적:** 개발자(또는 AI)가 Kotlin 코드를 수정하지 않고도 `app/src/main/assets/set/` 폴더에 직접 알림음/짧은 음악 파일을 추가·수정·삭제하고, 앱에 즉시 반영되도록 안내하는 설명서입니다.  
> **패키지:** `com.krdonon.timer`

---

## 1. 내장 알림음 폴더 및 기본 알림음 경로

```text
app/src/main/assets/
├── alarm_sound.mp3                  ← 기본 알림 소리 ("기본 알림음 > 기본 알림 소리")
├── sample_alarm.mp3                 ← 다운로드 샘플 복사 전용 파일 (삭제/수정 금지)
└── set/                             ← 내장 알림음 자동 탐색 루트 폴더
    ├── Melodic_Notification_7_WAV/
    │   ├── 01_Morning_Light.wav
    │   └── ...
    ├── Mini_Music_Notifications_7_WAV/
    │   └── ...
    └── Smartphone_Notification_80_WAV/
        ├── 01_Modern_Digital/
        ├── 02_Crystal_Chimes/
        ├── 03_Soft_Melodic/
        └── 04_Playful_Unique/
```

- **사용자 추가 내장 알림음 루트 경로:** `app/src/main/assets/set/`
- **기본 알림음 파일:** `app/src/main/assets/alarm_sound.mp3` (타이머 기본 사운드 및 요일 알람 기본 폴백 사운드 공용)

---

## 2. 새로운 하위 폴더 및 음악 파일 추가 방법

### 1) 새 하위 폴더 추가하기
1. `app/src/main/assets/set/` 아래에 원하는 이름의 폴더를 만듭니다.
   - 예: `app/src/main/assets/set/test/`
   - 다단계 하위 폴더도 지원합니다.
     - 예: `app/src/main/assets/set/MyPack/Calm/morning.wav`
2. 해당 폴더 안에 오디오 파일을 넣습니다.
3. 앱을 다시 빌드(APK 또는 AAB)하면 코드 수정 없이 자동으로 목록에 나타납니다.

### 2) 지원 오디오 확장자 (대소문자 무관)
- **`.wav`** (`.WAV`)
- **`.mp3`** (`.MP3`)
- **`.m4a`** (`.M4A`)
- `.md`, `.txt`, `.png`, `.jpg` 등 오디오가 아닌 파일은 자동으로 목록에서 제외됩니다.

### 3) `set/` 폴더 바로 아래에 파일 넣기
- `app/src/main/assets/set/my_bell.wav`처럼 하위 폴더 없이 바로 아래에 넣은 파일도 인식되며, 목록에서 **`기본 세트` / `Built-in Set`** 카테고리로 묶여 표시됩니다.

---

## 3. 카테고리와 목록이 자동으로 구성되는 원리

1. **`AssetManager` 재귀 탐색 (`BuiltinSoundCatalog.kt`)**
   - 내장 알림음 선택 화면(`BuiltinSoundPickerActivity`)을 열면 백그라운드 스레드(`Dispatchers.IO`)에서 `assets/set/` 및 모든 하위 폴더를 재귀적으로 탐색합니다.
2. **폴더 이름 → 카테고리 이름**
   - 1단계 폴더(`test`)는 그대로 `test`로, 다단계 폴더(`Smartphone_Notification_80_WAV/01_Modern_Digital`)는 `Smartphone_Notification_80_WAV / 01_Modern_Digital` 형태로 표시됩니다.
   - 오디오 파일이 하나도 없는 **빈 폴더는 목록에 표시되지 않습니다.**
3. **확장자 제거 및 다국어·공백 파일명 지원**
   - 목록에는 파일 확장자(`.wav`, `.mp3`, `.m4a`)를 제외한 이름만 표시됩니다.
   - 한글, 영어, 일본어, 공백이 포함된 폴더/파일 이름을 지원하며, 서로 다른 폴더에 같은 파일명이 있어도 **전체 상대 경로**(`folder/file.wav`)로 구분해 저장합니다.
4. **자연 정렬 (Natural Sort)**
   - 폴더와 파일 모두 숫자 크기를 인식하는 자연 정렬을 사용합니다.
   - 예: `notification_2.wav`가 `notification_10.wav`보다 먼저 표시됩니다.

---

## 4. 파일 이름 변경 및 삭제 방법

- **이름 변경:** `app/src/main/assets/set/` 내부에서 파일명 또는 폴더명을 바꾼 뒤 앱을 다시 빌드하면 새 이름으로 목록에 반영됩니다.
- **파일 삭제:** 더 이상 사용하지 않는 파일을 폴더에서 삭제하고 재빌드하면 목록에서 즉시 사라집니다.

### 현재 선택된 알림음을 삭제했을 때의 동작
- 사용자가 이전에 선택한 내장 알림음 파일이 앱 업데이트 과정에서 삭제되거나 다른 폴더로 이동된 경우, 앱이 해당 파일이 존재하지 않음을 감지하고 **자동으로 기본 알림음(`alarm_sound.mp3`)으로 안전하게 복귀**합니다.
- 타이머 종료 알림 시 손상되거나 누락된 파일로 인해 소리가 울리지 않는 상황을 막기 위해 즉시 기본 알림음으로 폴백 재생합니다.

---

## 5. APK 및 AAB 재빌드 방법

Android `assets/` 폴더는 앱 빌드 시 패키징되므로 파일을 추가·수정·삭제한 뒤에는 반드시 다시 빌드해야 합니다.

```bash
# 디버그 APK 빌드 및 단위 테스트
./gradlew :app:assembleDebug testDebugUnitTest

# 릴리즈 APK 빌드
./gradlew :app:assembleRelease

# Google Play 스토어 배포용 AAB 빌드
./gradlew :app:bundleRelease
```

---

## 6. 권장 오디오 사양 및 용량 관리

| 항목 | 권장 사양 |
| :--- | :--- |
| **포맷** | WAV (Uncompressed PCM), MP3, M4A (AAC) |
| **샘플레이트** | `44.1 kHz` 또는 `48 kHz` |
| **비트 깊이 (WAV)** | `16-bit` PCM 권장 (24-bit/32-bit float는 일부 구형 기기 `MediaPlayer`에서 호환성 문제가 날 수 있음) |
| **비트레이트 (MP3/M4A)** | `128 kbps` ~ `192 kbps` |
| **알림음 길이** | **1초 ~ 10초 이내** 권장 (미리 알림은 최대 10초 제한, 실제 타이머 종료 알림은 설정한 지속 시간 동안 반복 재생) |
| **파일당 용량** | 가능하면 **100 KB ~ 1 MB 이내** 권장 (짧고 반복 가능한 루프 또는 원샷 톤) |

### 앱 설치 용량 증가 주의
- `app/build.gradle.kts`에 `androidResources { noCompress += listOf("wav", "mp3", "m4a") }`가 설정되어 있어, `AssetManager.openFd()`로 무복사·고속 재생이 가능합니다.
- 비압축 패키징 특성상 **추가한 WAV/MP3/M4A 파일 용량만큼 APK/AAB 및 앱 설치 용량이 거의 그대로 증가**합니다. 대용량 WAV 파일을 많이 넣을 경우 M4A(AAC) 또는 MP3로 변환하면 용량을 크게 절감할 수 있습니다.

---

## 7. 문제 해결 (트러블슈팅)

### 오디오 파일이 목록에 나타나지 않는 경우
1. 파일 경로가 `app/src/main/assets/set/...` 안쪽인지 확인하세요. (`assets/` 바로 아래에 넣으면 `set/` 탐색 대상에 포함되지 않습니다.)
2. 확장자가 `.wav`, `.mp3`, `.m4a` 중 하나인지 확인하세요. (`.ogg`, `.flac` 등 다른 확장자는 무시됩니다.)
3. 파일을 추가한 뒤 **앱을 다시 빌드·설치**했는지 확인하세요.
4. 폴더 안에 유효한 오디오 파일이 1개 이상 들어있는지 확인하세요. (빈 폴더는 숨겨집니다.)

### 목록에는 보이는데 음악이 재생되지 않는 경우
1. **음량 슬라이더 확인:** 내장 알림음 선택 화면 하단의 음량 슬라이더가 `0%`로 내려가 있지 않은지 확인하세요.
2. **오디오 인코딩 확인:** 32-bit float WAV 등 비표준 코덱이거나 0바이트/손상 파일이면 `MediaPlayer`가 재생하지 못하고 안내 메시지를 띄운 뒤 기존 선택을 유지합니다. `16-bit PCM WAV` 또는 `MP3 / M4A(AAC)`로 다시 인코딩해 보세요.
3. **진동 모드 확인 (실제 타이머 알림 시):** 타이머가 `진동` 모드이거나, 설정의 **휴대폰 진동 모드 연동**이 켜진 상태에서 휴대폰이 진동 모드이면 소리가 나지 않고 진동만 울립니다.

---

## 8. 내장 알림음·설정·미리 알림 관련 핵심 파일 위치

| 파일 경로 | 역할 |
| :--- | :--- |
| `app/build.gradle.kts` | `wav`, `mp3`, `m4a` 비압축 패키징(`noCompress`) 설정 |
| `app/src/main/java/com/krdonon/timer/alarm/BuiltinSoundCatalog.kt` | `AssetManager` 재귀 탐색, 자연 정렬, `openFd()`/임시 캐시 폴백 재생 |
| `app/src/main/java/com/krdonon/timer/alarm/BuiltinPreviewPlayer.kt` | 내장 알림음 화면 전용 1회 미리 듣기 재생기 (알람 울림 시 자동 중단) |
| `app/src/main/java/com/krdonon/timer/alarm/BuiltinSoundPickerActivity.kt` | 내장 알림음 선택 화면 (`TARGET_TIMER` / `TARGET_WEEKDAY_ALARM`), 하단 음량 슬라이더(0~100%) 제어 |
| `app/src/main/java/com/krdonon/timer/alarm/BuiltinSoundAdapter.kt` | 카테고리 헤더/라디오 버튼 목록 `RecyclerView.Adapter` |
| `app/src/main/java/com/krdonon/timer/alarm/TimerAlarmPrefs.kt` | 타이머 전용 사운드 타입(`DEFAULT`/`BUILTIN`/`CUSTOM`), 음량, 진동 연동, 미리 알림 설정 저장 및 마이그레이션 |
| `app/src/main/java/com/krdonon/timer/alarm/AlarmSoundPrefs.kt` | 요일 알람 전용 사운드 타입(`DEFAULT`/`BUILTIN`/`CUSTOM`), 음량(0~100%) 저장 및 마이그레이션 |
| `app/src/main/java/com/krdonon/timer/alarm/TimerSoundPickerHelper.kt` | 설정 화면·타이머·요일 알람 공용 사용자 오디오 파일 선택(`ACTION_OPEN_DOCUMENT`) 헬퍼 |
| `app/src/main/java/com/krdonon/timer/alarm/AlarmService.kt` | 실제 타이머 종료 알람 재생 (음량 비율 반영 페이드인, 진동 연동, 기본 `assets/alarm_sound.mp3` 폴백) |
| `app/src/main/java/com/krdonon/timer/alarm/WeekdayAlarmService.kt` | 요일 알람 재생 (요일 알람 전용 사운드·음량 적용, 기본 `assets/alarm_sound.mp3` 폴백) |
| `app/src/main/java/com/krdonon/timer/alarm/PreAlarmScheduler.kt` | 메인/보조 타이머별 독립 미리 알림 예약·취소·중복 실행 방지 |
| `app/src/main/java/com/krdonon/timer/alarm/PreAlarmReceiver.kt` | 미리 알림 브로드캐스트 수신 및 실행 회차/상태 검증 |
| `app/src/main/java/com/krdonon/timer/alarm/PreAlarmPlaybackManager.kt` | 미리 알림 일반 알림 표시 및 10초 이내 1회 재생/짧은 진동 처리 |
| `app/src/main/java/com/krdonon/timer/SettingsFragment.kt` | 테마, 휴대폰 진동 모드 연동, 미리 알림(스위치+다이얼), 타이머/요일 알림 소리 선택, 언어 설정 UI |
| `app/src/main/java/com/krdonon/timer/TimerFragment.kt` | 소리 선택 버튼(터치=사용자 파일, 길게 누르기=내장 알림음 선택 화면) 및 사운드 라벨 동기화 |
| `app/src/main/java/com/krdonon/timer/alarmclock/AlarmEditActivity.kt` | 요일 알람 편집 화면 소리 변경(터치=사용자 파일, 길게 누르기=내장 알림음 선택 화면) 및 사운드 라벨 동기화 |
| `app/src/main/res/layout/activity_builtin_sound_picker.xml` | 내장 알림음 선택 화면 및 하단 고정 음량 슬라이더 레이아웃 |
| `app/src/main/res/layout/item_builtin_sound_category.xml` | 카테고리 제목 및 구분선 아이템 레이아웃 |
| `app/src/main/res/layout/item_builtin_sound_row.xml` | 라디오 버튼 사운드 행 레이아웃 |
| `app/src/main/res/layout/fragment_settings.xml` | 개편된 설정 메뉴 레이아웃 |

---

## 9. 향후 다른 AI가 이 기능을 수정할 때 주의해야 하는 사항

1. **폴더·파일 이름 하드코딩 금지:** `BuiltinSoundCatalog`는 반드시 `AssetManager` 동적 탐색을 유지해야 하며, 특정 폴더명이나 트랙 목록을 코드에 고정하지 마세요.
2. **타이머와 요일 알람 설정 분리 유지:** `TimerAlarmPrefs`(타이머 전용)와 `AlarmSoundPrefs`(요일 알람 전용)는 같은 내장 알림음 선택 UI(`BuiltinSoundPickerActivity`)를 재사용하더라도 저장소 키·음량·동작을 서로 통합하거나 덮어쓰지 마세요.
3. **`noCompress` 설정 유지:** `app/build.gradle.kts`에서 `wav`, `mp3`, `m4a`의 `noCompress`를 제거하면 `AssetManager.openFd()`가 실패하여 불필요한 캐시 복사 경로를 타게 됩니다.
4. **미리 듣기/미리 알림과 실제 종료 알람 분리 유지:**
   - 미리 듣기(`BuiltinPreviewPlayer`) 및 미리 알림(`PreAlarmPlaybackManager`)에서는 `AlarmService.start()`를 호출하지 마세요.
   - 미리 듣기 및 미리 알림은 시스템 `STREAM_ALARM` 볼륨을 최대로 강제 변경하지 않습니다.
   - 실제 종료 알람(`AlarmService` 및 `WeekdayAlarmService`)이 시작되면 미리 듣기와 미리 알림을 즉시 중단해 실제 알람이 우선하도록 유지해야 합니다.
5. **미리 알림 예약 경로 단일화:** 미리 알림 예약·취소·재계산은 `ClockService`가 단일 기준(Source of Truth)으로 관리합니다. `TimerFragment`에서 별도로 미리 알림을 중복 예약하지 마세요.
6. **기본 사운드 위치 유지:** 기본 알림음은 `app/src/main/assets/alarm_sound.mp3`이며 `AlarmService`와 `WeekdayAlarmService`가 공통으로 사용하므로 삭제하거나 경로를 임의로 바꾸지 마세요.
