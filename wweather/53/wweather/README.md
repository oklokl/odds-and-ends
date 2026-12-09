# WWeather (허리 날씨 앱)

기압(방재기상관측, AWS), 강수, 현재 온도, 풍향/풍속/습도, 현천(WW1 / WMO), 24시간·16일 예보, 대기질(CAMS) 정보를 보여주는 Android 앱입니다.  
기상청 APIHub(typ01 `nph-aws2_min`, `nph-aws2_min_ww1`) 및 Open-Meteo API를 선택하여 사용할 수 있으며, **백그라운드에서는 일절 실행되지 않고** 사용자가 화면에서 직접 조회를 요청할 때만 전경(Foreground)에서 동작합니다.

---

## 현재 주요 기능 (`versionName 51.0` / `targetSdk 37`)

### 1) 온디맨드(수동 시작) 날씨 조회 & 전경 1회성 대략 위치
- 앱 시작 시 자동으로 위치 권한을 요청하거나 GPS/네트워크를 호출하지 않고 대기 상태로 시작합니다.
- **[재접속]** 버튼을 누르면:
  - 선택/고정된 지역이 있는 경우: 위치 조회 없이 해당 지역 기준으로 즉시 조회합니다.
  - 선택/고정된 지역이 없는 경우: 전용 안내창(`dialog_location_prompt.xml`)에서 동의를 받은 뒤, Google Play `targetSdk = 37` 정책에 따라 **`ACCESS_COARSE_LOCATION`으로 전경 1회성 활성 위치**를 조회합니다.
- **고속 위치 조회 및 정확한 행정구역 판별**:
  - `CurrentLocationRequest` (`PRIORITY_BALANCED_POWER_ACCURACY`, `setMaxUpdateAgeMillis(0L)`, 5초 타임아웃) → `NETWORK_PROVIDER`(3.5초) → 최근 위치 폴백 순으로 빠르게 좌표를 확보합니다.
  - 확보한 좌표는 `Android Geocoder`(1.5초 타임아웃)로 실제 행정구역(`서울 강남구`, `서울 서초구` 등)을 우선 판별하고, 오프라인/미지원 시 `korea_regions.csv` 최근접 지역으로 폴백합니다. (참고: OS의 `ACCESS_COARSE_LOCATION` 약 2km 프라이버시 보정으로 경계 지역에서는 인접 구/시가 표시될 수 있으며, **[지역 열기] → [고정]**으로 원하는 지역을 고정할 수 있습니다.)
- 해외 지역(일본·미국 등)을 선택/고정한 상태에서는 기상청 국내 관측소로 오매칭하지 않도록 차단하며, Open-Meteo 모드 사용 또는 국내 지역 선택을 안내합니다.

### 2) 날씨 제공처 전환 (기상청 ↔ 오픈메타) & 24시간·16일 예보 · 대기질
- **[오픈메타 / 기상청]** 전환 버튼으로 데이터 제공처를 실시간으로 전환할 수 있습니다.
  - **기상청 (`KMA`)**: 방재기상관측소(`StationRepo`) 기준 `nph-aws2_min`(기압·온도·풍향·풍속·습도·강수) 및 `nph-aws2_min_ww1`(지리적으로 가장 가까운 현천 관측소) 데이터를 조회합니다.
  - **오픈메타 (`Open-Meteo`)**: 한국(`korea_regions.csv`)·일본(`japan_regions.csv`)·미국(`usa_regions.csv`) 지역 좌표 또는 현재 위치 좌표를 기준으로 `api.open-meteo.com` 모델 날씨와 WMO 코드를 조회하며, 선택 지역의 **현지 시간대(`timezone`, `utc_offset_seconds`)**를 메인 화면 상·하단 시계(`timeText`)와 주/야간 아이콘에 반영합니다.
- **예보 및 대기질 상세 화면**:
  - **[24시간 예보]** (`HourlyForecastActivity`), **[16일 예보]** (`DailyForecastActivity`), **[대기질 정보]** (`AirQualityActivity`, Open-Meteo Air Quality / CAMS) 전용 화면과 온도·기압·대기질 차트 및 예보 캐시를 제공합니다.
- **언어(한/영) 및 온도 단위(°C/°F) 전환**:
  - 메인 화면 하단에서 앱 언어(`EN`/`KR`)와 온도 단위(`°C`/`°F`)를 실시간 전환할 수 있습니다.

### 3) 전체 화면 다국가 지역 검색 (`[지역 열기]` · `RegionPickerActivity`)
- Open-Meteo 모드에서 **[지역 열기]** 버튼을 누르면 전체 화면 `RegionPickerActivity`가 열립니다(기상청 모드는 기존 국내 AWS 관측소 다이얼로그 유지).
- **고정 국가 순서 (아코디언 목록)**:
  1. **대한민국 (KR)**: 293개 시·군·구 (`korea_regions.csv`)
  2. **일본 (JP)**: 1,916개 지자체·구 (`japan_regions.csv`, 47개 도도부현 `prefkana` 포함)
  3. **미국 (US)**: 35,538개 도시·CDP·카운티·푸에르토리코 (`usa_regions.csv`)
- **다국어 정규화 검색 (`RegionSearchNormalizer`)**:
  - 한자(`東京`), 히라가나(`とうきょう`), 가타카나(`トウキョウ`), 반각 가타카나(`ﾄｳｷｮｳ`), 전각/반각 공백, 영문 대소문자(`los angeles`), 공백 기반 다중 토큰 AND 검색(`とうきょう しぶや` → `東京都 渋谷区`)을 지원하며, 일본어 IME 조합 중에도 실시간 디바운스(`150ms`, `Dispatchers.Default`) 필터링이 동작합니다.
- **고속 플링 · 터치 정지 · 우측 스크롤바 & 긴 지역명 가로 스크롤**:
  - `FastFlingRecyclerView`와 상단 `스크롤 감도` 원형 버튼(`1` · `2` · `3`)으로 관성 스크롤 속도를 조절할 수 있으며, 스크롤 중 화면을 터치하면 즉시 정지합니다.
  - 목록 우측 `RegionFastScrollerView` 드래그 핸들로 대용량 미국 목록도 원하는 위치로 바로 이동할 수 있습니다.
  - 상단 미리보기 바(`< [HorizontalScrollView] >`)에서 긴 지역명을 손가락 좌우 스와이프 또는 `<` / `>` 버튼으로 확인할 수 있으며, 목록 행도 `maxLines="3"`으로 잘림 없이 표시됩니다.
- **아이콘 액션 버튼**:
  - 상단 `<` 뒤로가기 및 우측 `나가기`, 하단 2행 아이콘 버튼(**검색**, **초기화**, **고정**, **확인**, **닫기**)을 제공합니다.

### 4) Edge-to-Edge 시스템 바 보호 · 폰트 크기 고정 & 카드형 UI
- `Theme.Wweather`(Light 기반 고대비 팔레트)와 `enableEdgeToEdge(SystemBarStyle.light(...))`, `systemBars() or displayCutout()` 및 IME 인셋을 적용해 상태바·펀치홀·하단 제스처 바·3버튼 내비게이션 바·키보드와 콘텐츠가 겹치지 않습니다.
- `FontScaleLock`을 모든 액티비티의 `attachBaseContext()`에 적용해 Android 디스플레이 설정의 글자 크기 확대와 무관하게 앱 내 폰트 배율을 `1.0`으로 고정하여 레이아웃 틀 깨짐을 방지합니다.
- 기상 요약 카드, 지표 카드, 둥근 모서리 이모지 카드, 고대비 위치/GPS 안내창, 취소 가능한 로딩 다이얼로그를 제공합니다.

### 5) 기압 상태 · 강수 · 현천 · 기온 · 풍향/풍속/습도 & 풍향 UI
- **기압 상태 분류**: `1010.00 hPa` 미만(아픔 · 나쁨), `1010.00 ~ 1016.00 hPa`(보통 · 정상), `1016.00 hPa` 초과(안아픔 · 좋음)로 이모지 및 문구를 표시합니다.
- **강수 판정**: 기상청 모드(`RE >= 0` 또는 결측 시 `RN-15m > 0`, 60분 이상 캐시 보호) 및 Open-Meteo 모드(강설/강우/WMO 코드) 지원.
- **[풍향 UI]**: `WindCompassDialogFragment`에서 상단 풍향계(`WindVaneView`)와 하단 실시간 나침판(`CompassView`, `TYPE_ROTATION_VECTOR` + 화면 회전 좌표계 보정)을 제공합니다.

### 6) 화면 이미지 저장 / 공유 & 진단 로그
- **[이미지 저장]**: 시스템 바 인셋 여백을 제외한 깔끔한 화면 전체를 PNG로 렌더링하여 `Downloads` 폴더에 저장합니다(12MP 상한 스케일링 및 저장 후 즉시 `bitmap.recycle()`).
- **[공유]**: 저장된 최신 PNG 이미지를 다른 앱으로 공유합니다.
- **[로그]**: `AppLog`에 기록된 내부 진단 로그(최대 120KB)를 확인, 복사, 공유합니다. **[재접속]** 시 자동 초기화됩니다.

---

## 백그라운드 비실행, 배터리 관리 및 개인정보/Play 정책

- **백그라운드 실행 없음**: [BACKGROUND_AND_BATTERY.md](BACKGROUND_AND_BATTERY.md)
- **개인정보 처리방침 (한글)**: [Privacy Policy.txt](Privacy%20Policy.txt) / [PRIVACY_POLICY.md](PRIVACY_POLICY.md)
- **Google Play 정책 (`targetSdk = 37`) 준수 점검**: [GOOGLE_PLAY_POLICY.md](GOOGLE_PLAY_POLICY.md)
- **변경 이력**: [CHANGELOG.md](CHANGELOG.md)

---

## 빌드 및 환경 설정

- **API 키 설정**: 프로젝트 루트의 `local.properties`에 기상청 APIHub 인증키를 설정합니다(Git 추적 제외).
  ```properties
  KMA_AUTH_KEY=발급받은_기상청_인증키
  ```
  `app/build.gradle.kts`가 이를 읽어 `BuildConfig.KMA_AUTH_KEY`로 주입합니다.
- **SDK 및 기술 스택**: `compileSdk 37` / `targetSdk 37` / `minSdk 24` / Java 17 / Kotlin `2.4.21` / AGP `9.6.0-alpha08` / OkHttp `5.5.1`

---

## 주요 파일 구조

- `app/src/main/java/com/krdonon/wweather/MainActivity.kt` — 메인 화면, Edge-to-Edge/인셋, 온디맨드 대략 위치·지오코더·날씨 조회, 현지 시간대 시계(`updateTimeBox`), 언어/단위 전환, 캡처/공유, 진단 로그
- `app/src/main/java/com/krdonon/wweather/RegionPickerActivity.kt` — 전체 화면 다국가(KR/JP/US) 지역 검색, 좌우 스크롤 미리보기, 감도 조절·고속 스크롤·고정/초기화 처리
- `app/src/main/java/com/krdonon/wweather/LocalRegionRepository.kt`, `RegionSearchNormalizer.kt` — KR/JP(`prefkana` 포함)/US CSV 로더, 인메모리 캐시 및 다국어 정규화 검색 엔진
- `app/src/main/java/com/krdonon/wweather/RegionPickerAdapter.kt`, `FastFlingRecyclerView.kt`, `RegionFastScrollerView.kt` — 아코디언 국가/지역 어댑터, 감도 `1/2/3` 관성 플링·터치 정지, 우측 드래그 스크롤바
- `app/src/main/java/com/krdonon/wweather/FontScaleLock.kt` — 앱 전역 폰트 배율 `1.0f` 고정 래퍼
- `app/src/main/java/com/krdonon/wweather/Aws2Ww1Client.kt` — 기상청 `nph-aws2_min_ww1` 전체 관측소 조회 및 최근접 현천 매칭/캐시
- `app/src/main/java/com/krdonon/wweather/OpenMeteoClient.kt`, `OpenMeteoForecastClient.kt`, `OpenMeteoForecastRepository.kt`, `ForecastFormatters.kt` — Open-Meteo 현재 날씨 및 24시간/16일 예보·DST/다중 시간대 처리
- `app/src/main/java/com/krdonon/wweather/OpenMeteoAirQualityClient.kt`, `OpenMeteoAirQualityRepository.kt`, `AirQualityActivity.kt`, `AirQualityFormatters.kt` — Open-Meteo 대기질 조회·차트·지수 화면
- `app/src/main/java/com/krdonon/wweather/HourlyForecastActivity.kt`, `DailyForecastActivity.kt`, `HourlyTemperatureChartView.kt`, `DailyTemperatureChartView.kt`, `DailyTempRangeBarView.kt` — 24시간/16일 예보 화면 및 차트 뷰
- `app/src/main/java/com/krdonon/wweather/Station.kt` — 기상청 방재기상관측(AWS) 관측소 좌표 목록 (`StationRepo`)
- `app/src/main/java/com/krdonon/wweather/WindCompassDialogFragment.kt`, `WindVaneView.kt`, `CompassView.kt` — 풍향계/나침판 팝업 UI
- `app/src/main/java/com/krdonon/wweather/AgeSignalsCompliance.kt` — Google Play Age Signals API (`0.0.6`) 연동
- `app/src/main/java/com/krdonon/wweather/AppLog.kt`, `AppHttpClient.kt` — 용량 제한(120KB) 내부 진단 로그 버퍼 및 공유 OkHttpClient
- `app/src/main/java/com/krdonon/wweather/AlarmScheduler.kt`, `PressureCheckReceiver.kt` — 레거시 백그라운드 알람 해제/차단 안전장치
- `app/src/main/res/layout/activity_main.xml`, `activity_region_picker.xml`, `dialog_region_picker.xml`, `dialog_location_prompt.xml` — 카드형 메인/지역선택/안내 레이아웃
- `app/src/main/res/values/themes.xml`, `colors.xml` — Light 고대비 테마 및 색상 토큰

---

## 데이터 출처 및 라이선스 안내

- **대한민국 날씨 (KMA 모드)**: 기상청 APIHub (`nph-aws2_min`, `nph-aws2_min_ww1`)
- **글로벌 날씨 · 예보 · 대기질 (Open-Meteo 모드)**: Open-Meteo Forecast API & Copernicus Atmosphere Monitoring Service (CAMS ENSEMBLE) — [Open-Meteo Terms / CC BY 4.0](https://open-meteo.com/en/terms) (비상업/표기 기준 확인 필요)
- **대한민국 행정구역 좌표 (`app/src/main/assets/korea_regions.csv`)**: 대한민국 시·군·구 행정구역 위경도 공공 데이터 (295행, 293개 고유 지역)
- **일본 지방자치단체 좌표 (`app/src/main/assets/japan_regions.csv`)**: 일본 지방공공단체 공개 목록 ([code4fukui/localgovjp](https://github.com/code4fukui/localgovjp), CC0 기반 + 47개 도도부현 `prefkana` 히라가나 매핑, 1,916개 지자체·구 — 원본 일본어 명칭·가나·좌표 보존)
- **일본 전국 우편번호 및 좌표 (`app/src/main/assets/japan_postal_codes.csv`)**:
  - 일본우편(Japan Post) 공개 우편번호 주소 데이터 (`utf_ken_all.zip` — 住所の郵便番号, 120,882행)
  - GeoNames Postal Code Data (`JP.zip`, [https://www.geonames.org/](https://www.geonames.org/)) — **CC BY 4.0** ([https://creativecommons.org/licenses/by/4.0/](https://creativecommons.org/licenses/by/4.0/)). 일본우편 주소와 GeoNames 좌표를 병합·가공했으며, 일부 항목은 일본 지자체 대표 좌표를 적용했습니다. 원본 데이터는 정확성·완전성을 보증하지 않습니다.
- **미국 지역 좌표 (`app/src/main/assets/usa_regions.csv`)**: U.S. Census Bureau 2026 Gazetteer Files (퍼블릭 도메인) 및 Census 2025 인구 추정치 (`sub-est2025.csv`, `co-est2025-alldata.csv`, 22,624개 지역 보강) · 주요 도시 별칭 보강 (`usa_all_2026` 기반, 독립시/통합시 중복 47건 정리 후 35,538개 지역)
- **미국 전국 우편번호 및 좌표 (`app/src/main/assets/usa_postal_codes.csv`)**:
  - GeoNames Postal Code Data (`US.zip`, 41,490건, [https://www.geonames.org/](https://www.geonames.org/)) — **CC BY 4.0** ([https://creativecommons.org/licenses/by/4.0/](https://creativecommons.org/licenses/by/4.0/))
  - U.S. Census Bureau 2026 ZCTA Gazetteer (`2026_Gaz_zcta_national.zip`, 미국령 등 보충 149건, 퍼블릭 도메인)
  - 참고: ZCTA는 통계용 우편번호 근사 영역이며 실제 USPS 배달 우편번호(PO Box 등)와 완전히 일치하지 않을 수 있습니다.
