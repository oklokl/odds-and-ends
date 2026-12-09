# WWeather 대기질 SVG 아이콘

- 18종 × 2가지 버전 = SVG 36개
- color/: 항목별 컬러 아이콘. 색은 항목 구분용이며 대기질 위험도를 의미하지 않습니다.
- monochrome/: 단색 아이콘. Android의 tint를 사용해 테마 또는 상태별 색상 적용 가능.
- 크기: 64 × 64, viewBox=0 0 64 64, 투명 배경, 기본 선 굵기 2.8.
- 외부 이미지, 폰트, CSS, 필터, 그라데이션 없음. 화학 기호도 벡터 경로로 구성.
- preview_light.png / preview_dark.png: 컬러 아이콘 미리보기.

## Android 적용
1. 원본 SVG는 디자인 자산 폴더 등에 보관합니다. Android res/drawable에는 SVG를 그대로 넣지 말고 Vector Drawable XML로 변환합니다.
2. Android Studio > res/drawable 우클릭 > New > Vector Asset > Local file (SVG, PSD)에서 SVG를 선택합니다.
3. 리소스 이름을 ic_air_pm10, ic_air_uv_index 등으로 설정하고 필요한 크기로 적용합니다.
4. 컬러 아이콘은 tint를 적용하지 않고, 단색 아이콘은 테마에 맞는 tint를 적용합니다. 동일한 이름으로 두 버전을 동시에 변환할 경우 접미사를 구분하세요.
5. 화면에서는 24~40dp 정도로 시작하고 화학 기호나 AQI 표시가 작다면 32~40dp로 조정하세요. 접근성을 위해 필요 시 별도 텍스트 라벨을 제공합니다.
6. 실제 프로젝트의 Vector Asset 변환 및 렌더링은 Android Studio에서 검증해야 합니다.

## 파일 목록

| SVG 파일 | 한국어 | English |
|---|---|---|
| pm10.svg | 미세먼지 | PM10 |
| pm2_5.svg | 초미세먼지 | PM2.5 |
| dust.svg | 황사 관련 광물성 먼지 | Mineral dust |
| uv_index.svg | 자외선 지수 | UV index |
| uv_index_clear_sky.svg | 맑은 하늘 자외선 | Clear-sky UV |
| ozone.svg | 오존 | Ozone · O₃ |
| carbon_monoxide.svg | 일산화탄소 | Carbon monoxide · CO |
| nitrogen_dioxide.svg | 이산화질소 | Nitrogen dioxide · NO₂ |
| sulphur_dioxide.svg | 이산화황 | Sulphur dioxide · SO₂ |
| us_aqi.svg | 미국 대기질 지수 | US AQI |
| european_aqi.svg | 유럽 대기질 지수 | European AQI |
| aerosol_optical_depth.svg | 에어로졸 광학 두께 | Aerosol optical depth |
| air_quality.svg | 대기질 정보 | Air quality |
| forecast_hourly.svg | 시간별 대기질 예보 | Hourly forecast |
| forecast_daily.svg | 일별 대기질 예보 | Daily forecast |
| refresh.svg | 새로고침 | Refresh |
| info.svg | 데이터 출처 및 안내 | Information |
| no_data.svg | 데이터 없음 | No data |

## 사용 안내
WWeather용으로 새로 작성한 아이콘입니다. 앱에 자유롭게 사용 및 수정할 수 있습니다. dust는 황사 발생 확정 표시가 아니라 광물성 먼지 농도 항목에 사용하세요.
