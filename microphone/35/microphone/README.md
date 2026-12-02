# 상단 마이크 (Microphone) - Android 프리미엄 음성 녹음기

상단/하단 내장 마이크, 스테레오, USB-C 외장 마이크 및 블루투스 마이크를 선택하여 고해상도(최대 192kHz WAV / M4A / MP3)로 녹음하고, 기기 내에만 안전하게 보관하는 **100% 온디바이스(On-Device) 안드로이드 녹음 앱**입니다.

---

## 🎯 주요 기능

### 1. 마이크 입력 선택 및 USB-C 외장 마이크 지원
- **자동 감지 (추천 기본값)**:
  - USB-C 외장 마이크/오디오 인터페이스/USB DAC·ADC가 연결되면 **스테레오 설정이 켜져 있어도 내장 마이크를 사용하지 않고 USB-C 외장 마이크를 우선 적용**합니다 (USB가 모노만 지원하면 USB 모노 1ch로 자동 호환).
  - USB-C 미연결 시 블루투스(활성화된 경우) 또는 내장 마이크(상단/하단/스테레오)로 동작합니다.
- **상단 내장 마이크**: 상단/전면 지향성 마이크(`CAMCORDER`)를 활용하여 인터뷰, 강의, 전방 녹음에 최적화
- **하단 내장 마이크**: 통화용 하단 마이크(`MIC`)를 활용하여 일반적인 음성 메모 및 가까운 소리 녹음에 최적화
- **USB-C 외장 마이크**:
  - `AudioManager.getDevices(GET_DEVICES_INPUTS)` 및 `AudioDeviceCallback`으로 `TYPE_USB_DEVICE`, `TYPE_USB_HEADSET`, `TYPE_USB_ACCESSORY` 감지
  - 연결된 마이크 이름, 연결 여부, 지원 샘플링 주파수, 지원 비트 깊이, 지원 채널 수, 선택 장치 및 실제 라우팅 장치 표시
  - `AudioRecord.setPreferredDevice()` 지정 및 `getRoutedDevice()` 검증으로 USB 연결 시 내장 마이크로 잘못 녹음되는 문제 방지
  - 녹음 중 USB-C 마이크 분리 시 다른 마이크로 무단 전환하지 않고 현재까지의 파일을 정상 마무리·보존 후 사용자 알림 안내
  - 표준 USB 오디오는 시스템 오디오 라우팅을 우선 사용하며 불필요한 USB 권한 팝업 미표시 (과도한 전력 요구/미지원 장치 진단 안내 포함)
- **블루투스 마이크**: BLE Audio(`TYPE_BLE_HEADSET`) 및 클래식 HFP/SCO(`TYPE_BLUETOOTH_SCO`) 지원
- **스테레오 녹음 (상단+하단 동시 녹음)**: 내장 녹음 시 2채널 스테레오 캡처 요청 (하드웨어 미지원 시 모노 폴백)

### 2. 고품질 녹음 포맷 & 최대 192kHz 고해상도 WAV 지원
- **WAV 고해상도 직접 녹음 (`AudioRecord` 스트리밍)**:
  - **샘플링 주파수 (3열 그리드 선택)**: `16kHz`, `22.05kHz`, `32kHz`, `44.1kHz`, `48kHz (기본값)`, `88.2kHz`, `96kHz`, `176.4kHz`, `192kHz`
  - **비트 깊이**:
    - `16bit PCM` (기본값, WAV AudioFormat = 1)
    - `24bit PCM` (API 31+ `ENCODING_PCM_24BIT_PACKED` 우선, 필요 시 Float 기반 24bit 정밀 변환, 3바이트 리틀엔디언 패킹)
    - `32bit Float PCM` (IEEE 754 부동소수점 WAV AudioFormat = 3, 4바이트 리틀엔디언)
  - **실제 지원 음질 자동 감지 & 리샘플링 투명 표시**:
    - `AudioDeviceInfo` (`sampleRates`, `encodings`, `channelCounts`, API 31+ `audioProfiles`) 및 `AudioRecord.getMinBufferSize()` / `STATE_INITIALIZED` 호환성 검사
    - 16bit 전용 장치에서 24bit/32bit 단순 비트 확장 차단 및 미지원 버튼 비활성화·사유 표시
    - `AudioRecordingConfiguration`의 `getFormat()`과 `getClientFormat()`을 비교하여 시스템 리샘플링/변환 여부 및 설정 규격 vs 실제 입력 규격을 구분 표시
  - **실시간 예상 녹음 용량 표시**: 비트레이트, 1분/1시간/24시간 예상 용량, 3.7GB 자동 파일 분할 주기, 현재 여유 공간 기준 녹음 가능 시간(`Long` 연산으로 오버플로 방지)
- **M4A & 고음질 MP3 완벽 지원**:
  - 표준 M4A 즉시 저장 및 순수 Java LAME(`jump3r`) 파이프라인 MP3 변환 저장 지원
  - USB-C 외장 마이크 라우팅(`MediaRecorder.setPreferredDevice` API 28+) 지원
  - 음질 선택: 고음질(256kbps), 중간(128kbps), 저음질(64kbps) 48kHz

### 3. 장시간 녹음 안전성 및 파일 보호
- **3.7GB 자동 파일 분할**: M4A 및 WAV 모두 Block Align 경계를 유지하며 3.7GB 도달 시 무중단 분할 저장
- **비정상 종료 복구**: 앱 재실행 시 미저장 녹음 및 손상된 WAV 헤더(`RIFF`/`data` 크기) 자동 검사·복구
- **배터리 보호 자동 저장**: 미충전 상태에서 배터리 5% 이하 도달 시 안전 종료 후 즉시 자동 저장
- **일반 캐시 분리 및 40분 미사용 자동 정리**: 녹음 파일·설정은 보호하며 삭제 가능한 임시 캐시만 정리
- **녹음 파일 정리 도구**: 용량/기간/길이 조건 스캔 후 일괄 휴지통·완전 삭제·카테고리 이동·Download/Music 내보내기 및 이동

### 4. 직관적인 모달 플레이어 & A-B 구간 반복
- **중앙 모달 플레이어 팝업**: 하단 내비게이션 바와 겹치지 않는 반투명 딤드 다이얼로그, 시크바, A-B 구간 반복, 다음 녹음 자동재생

### 5. 완벽한 백그라운드 안정성 및 프라이버시
- **포그라운드 서비스 & WakeLock 최적화**: 전환 구간만 짧은 타임아웃 WakeLock으로 보호하여 배터리 효율 및 Android Vitals 준수
- **100% 온디바이스 개인정보 보호**: `INTERNET` 권한 없음, 광고/트래커 SDK 없음

---

## 🛠️ 기술 스택 및 아키텍처

- **Language**: Kotlin 2.x
- **Build System**: Gradle 9.x / AGP 9.x (`android.builtInKotlin=true`, `android.newDsl=true`)
- **UI Toolkit**: Jetpack Compose, Material 3
- **Architecture**: MVVM + StateFlow 반응형 아키텍처
- **Media Engine**:
  - M4A Recording: Android `MediaRecorder` + `AudioManager`
  - WAV Recording: `AudioRecord` 스트리밍 + `WavFileCodec` (16/24bit PCM, 32bit IEEE Float WAV, Block-Align 3.7GB 분할)
  - Capability & USB Engine: `AudioDeviceCapabilityHelper` (`AudioDeviceInfo`, `AudioDeviceCallback`, `AudioRecordingConfiguration`, `UsbManager` 진단)
  - Playback: Android `MediaPlayer` + `PlaybackService`
  - MP3 Encoding: `AudioConverter` (MediaCodec AAC Decoder + Pure Java LAME `jump3r` Encoder, 16 KB Page-size 완벽 호환)
- **Storage**:
  - Settings: Android Jetpack DataStore Preferences
  - Audio Files: App-specific Sandbox Storage + MediaStore Downloads / Music Provider

---

## 📋 권한 안내

| 권한 명칭 | 구분 | 사용 목적 |
| :--- | :--- | :--- |
| `RECORD_AUDIO` | 필수 | 내장/USB-C/블루투스 마이크를 통한 음성 녹음 |
| `FOREGROUND_SERVICE` 계열 | 필수 | 화면 꺼짐 시에도 백그라운드 녹음/재생 서비스 유지 |
| `POST_NOTIFICATIONS` | 선택 (Android 13+) | 백그라운드 녹음/재생 상태 알림바 컨트롤 및 USB/저장공간 경고 |
| `READ_PHONE_STATE` / `ANSWER_PHONE_CALLS` | 선택 | '녹음 중 전화 차단' 기능 사용 시 수신 전화 자동 거절 |
| `BLUETOOTH_CONNECT` | 선택 (Android 12+) | 블루투스 무선 마이크 연결 감지 및 녹음 지원 |
| `MODIFY_AUDIO_SETTINGS` | 선택 | 블루투스 마이크(SCO) 녹음 시 오디오 입력 경로 라우팅 |
| `WAKE_LOCK` | 필수 | 녹음 시작/종료 전환 구간의 안정성 보장 |
| `READ/WRITE_EXTERNAL_STORAGE` | 하위 호환 | Android 9 이하 구형 OS 호환용 |

---

## 🏗️ 프로젝트 구조

```text
com.krdonon.microphone/
├── compliance/          # 구글 플레이 연령 신호(Age Signals) 준수
├── data/
│   ├── model/           # 데이터 모델 (AppSettings, WavSampleRate, WavBitDepth, MicInputSelection, RecordingFile, Category 등)
│   └── repository/      # 저장소 (RecordingRepository, SettingsRepository, CategoryRepository)
├── service/             # 백그라운드 서비스 및 상태 매니저
│   ├── RecordingService.kt        # 녹음 포그라운드 서비스 (전화 차단, 배터리/저장공간 감시)
│   ├── RecordingStateManager.kt   # 녹음 실시간 상태 (진폭, 경과시간, 입력모드, ActiveRecordingAudioSpec)
│   ├── RecordingSaveManager.kt    # 앱 수명 기준 안전 저장/MP3 변환 관리자
│   ├── PlaybackService.kt         # 재생 포그라운드 서비스 (자동 연속재생, A-B 반복)
│   ├── PlaybackStateManager.kt    # 재생 실시간 상태
│   └── PhoneStateReceiver.kt      # 전화 수신 감지
├── ui/
│   ├── theme/
│   │   ├── MainViewModel.kt       # 설정, 목록, USB 장치 감시, WAV 호환성 리포트 상태 관리
│   │   └── screens/
│   │       ├── HomeScreen.kt                  # 메인 녹음 목록 및 복구 배너
│   │       ├── RecordingScreen.kt             # 녹음 진행, 실제 입력 규격 표시 및 저장 다이얼로그
│   │       ├── SettingsScreen.kt              # 설정 메인 화면
│   │       ├── WavAndUsbSettingsSection.kt    # USB-C 장치 정보, WAV 3열 주파수/비트 깊이/예상 용량 UI
│   │       ├── RecordingCleanupSection.kt     # 조건별 녹음 파일 정리 UI
│   │       ├── CategoryManagementScreen.kt    # 카테고리 관리 화면
│   │       └── AudioPlayerPopup.kt            # 중앙 모달 오디오 플레이어 (A-B 반복)
└── utils/               # 유틸리티
    ├── AudioRecorder.kt               # MediaRecorder(M4A) + AudioRecord(WAV) 엔진, USB 분리 감시
    ├── AudioDeviceCapabilityHelper.kt # USB-C/블루투스/내장 마이크 지원 규격 검사 및 AudioDeviceCallback
    ├── WavFileCodec.kt                # 16/24bit PCM & 32bit IEEE Float WAV 헤더 및 샘플 인코딩
    ├── WavSpecCalculator.kt           # Long 기반 WAV 비트레이트/예상 용량/분할 시간 계산기
    ├── AudioValidationHelper.kt       # M4A/MP3/WAV(16·24·32bit Float) 무결성 검증 및 헤더 복구
    ├── PendingRecordingManager.kt     # 미저장/분할 녹음 세션 보호 및 비정상 종료 복구
    ├── SplitRecordingTracker.kt       # 3.7GB 분할 파일 추적
    ├── StorageSpaceHelper.kt          # 저장 공간 검사
    ├── BatteryProtectionPolicy.kt     # 배터리 5% 이하 긴급 자동 저장 정책
    ├── CacheCleaner.kt / AutoCacheCleanupManager.kt
    └── mp3/AudioConverter.kt          # AAC -> Pure Java LAME MP3 변환기
```

---

## 📱 시스템 요구사항

- **최소 SDK (minSdk)**: Android 8.0 (API 26)
- **타겟 SDK (targetSdk)**: Android 15 / 16 / 17 (API 37)
- **컴파일 SDK (compileSdk)**: API 37
- **Java 호환성**: Java 21

---

## 👨‍💻 개발 및 라이선스

- **개발자**: krdonon (상단 마이크 개발팀)
- **문의 전자우편**: `don4444@duck.com`
- 본 프로젝트는 순수 온디바이스 환경에서 최고의 안정성과 보안을 제공하는 것을 목표로 합니다.
