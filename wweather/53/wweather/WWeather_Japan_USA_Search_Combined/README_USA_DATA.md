# WWeather 미국 지역 검색 개선 — 이전 패키지의 참고 설명 (2026-12-10)

이 문서는 이전 미국 패키지의 출처와 생성 방법을 보존한 것입니다. 현재 통합 ZIP에는 SAMPLE CSV가 없으며, 실제 작업 지시는 IMPLEMENTATION_PROMPT.md를 우선합니다.

## 바로 사용 가능한 파일
- `usa_all_2026.csv`: 첨부 원본 35,585개 지역의 기존 9열과 GEOID·좌표를 모두 보존. 뒤에 5개 열 추가. UTF-8, 헤더 기반 CSV 파싱 권장. 2025년 7월 1일 인구 확인 자료 38개 지역, 수동 검색 별칭 12개 지역. 다른 지역 인구는 빈 값(미확인). 기존 데이터 자체를 삭제하지 않음. 원본 순서는 검색 편의를 위해 변경함.
- `japan_regions_prefkana.csv`: 첨부 ZIP의 일본 파일을 바이트 단위 그대로 복사. 교체할 필요 없음.
- `usa_postal_codes_SAMPLE.csv`: 10001 및 90210 두 개의 GeoNames 좌표 예제만 포함. 전국 우편번호 파일이 아니므로 전국 지원으로 표기하지 말 것. 정식 전국 파일과 중복으로 사용하지 말 것.
- `IMPLEMENTATION_PROMPT.md`: 제미나이에게 전달할 최소 변경 지시.
- `build_full_usa.py`: 인터넷 접속 가능한 개발 PC에서 전국 인구/우편번호 자료를 다운로드하고 병합하는 선택적 오프라인 데이터 생성 도구. 앱에 포함할 필요 없음.

## 추가 열
`population` 실제 인구 추정치(미확인 공란), `population_year` 기준 연도, `aliases` 파이프(|) 구분 검색 별칭, `display_name` 지역 표시용 이름(뉴욕 5개 자치구 포함), `search_priority` 정렬 보조값(2: 확인된 10만 이상 place, 1: 기타 비 CDP place, 0: CDP/카운티). 우선순위는 인구 추정치가 아니며 검색 일치도를 대체하지 않는다. 국가/주/지역 유형/GEOID 기존 식별자를 유지한다. CSV 행 정렬만으로는 앱 자체의 정렬이 바뀌지 않을 수 있다.

## 전국 자료 추가 (선택)
이 환경에서는 외부 원본 파일 다운로드가 DNS/접속 오류로 실패했다. 따라서 첨부된 CSV는 부분 인구 보강본이며 전국 우편번호는 포함되어 있지 않다. 윈도우에서 압축을 풀고 폴더에서 터미널을 열어 Python 3로 다음 명령을 실행한다.

```
py build_full_usa.py --download
```

정상 종료하면 `full/usa_all_2026.csv`, `full/usa_postal_codes.csv`가 생성된다. 원래 파일을 덮어쓰지 않는다. 다운로드가 안 되면 아래 원본 세 파일을 직접 내려받고 다음 방식으로 실행할 수 있다(GeoNames는 선택).

```
py build_full_usa.py --places sub-est2025.csv --counties co-est2025-alldata.csv --zcta 2026_Gaz_zcta_national.zip --labels US.zip
```

`--labels US.zip`을 생략하면 ZCTA 좌표와 우편번호는 생성되지만 도시명/주 이름이 비어 있다. 인구 자료는 공식 Census 2025 incorporated place 전체(SUMLEV 162)와 county(SUMLEV 050)의 GEOID로 결합한다. CDP 등 자료 범위 밖이거나 연도별 행정구역 변경으로 매칭되지 않는 곳은 공란을 유지한다. 모든 도시의 인구를 제공하는 방식은 아니다. ZCTA는 2020 Census 블록에 기초한 우편번호 근사 영역이며 USPS 전체 배달 ZIP 목록과 다르다. PO Box나 일부 기업 전용 ZIP 등은 없을 수 있다. 5자리 문자열을 보존한다. 좌표는 각 ZCTA 대표 내부 좌표이며 도시 대표 좌표를 복제하지 않는다. GeoNames는 선택적인 ZIP 도시/주 명칭에만 쓰며 오래된 명칭일 수 있다. ZIP 자료는 별도 목록으로 관리하고 검색 시에만 노출한다. `country_code=US`는 앱 검색 그룹(미국 영토 포함)이며 국가 코드 판정에 쓰지 않는다.

## 출처
- 기존 행정구역 좌표: 사용자 제공 US Census 2026 Gazetteer CSV. https://www.census.gov/geographies/reference-files/time-series/geo/gazetteer-files.html
- 인구(상위 도시 및 일부 증가 도시): https://www.census.gov/newsroom/press-releases/2026/vintage-2025-city-town-pop-estimates.html
- 인구(상위 카운티): https://www.census.gov/popclock/data/population.php/rank (2025 값은 Census 2025 population clock/estimates, API의 날짜 필드는 표시하지 않음)
- 인구(샌프란시스코, 라스베이거스, 보스턴, 마이애미): Census 2025 추정치 재게시 https://statranker.org/cities-urban-life/largest-u-s-cities-by-population-2026-snapshot-based-on-2025-census-estimates/ 및 https://comparethedata.com/rankings/largest-cities/
- 뉴욕 자치구 매핑: https://portal.311.nyc.gov/article/?kanumber=KA-02877
- 전체 도시 인구 원본: https://www2.census.gov/programs-surveys/popest/datasets/2020-2025/cities/totals/sub-est2025.csv
- 전체 카운티 인구 원본: https://www2.census.gov/programs-surveys/popest/datasets/2020-2025/counties/totals/co-est2025-alldata.csv
- 전국 ZCTA 원본: https://www2.census.gov/geo/docs/maps-data/data/gazetteer/2026_Gazetteer/2026_Gaz_zcta_national.zip
- ZCTA 설명: https://www.census.gov/programs-surveys/geography/guidance/geo-areas/zctas.html
- 예제 ZIP: GeoNames https://www.geonames.org/postal-codes/US/NY/new-york.html 및 https://www.geonames.org/postal-codes/3348854 ; 전체 선택 명칭 원본 https://download.geonames.org/export/zip/US.zip . GeoNames 출처 및 해당 원본 배포 라이선스(CC BY, 배포 README의 버전 확인)를 앱에 표기. https://www.geonames.org/export/zip/
- 일본: 입력 파일 그대로, 기존 출처 및 조건 유지.

## 검증과 주의
원본 기존 9열 전수 비교, 지역 수, 지역 유형+GEOID 유일성, 좌표 범위, 일본 파일 바이트 일치 검사. 실제 Kotlin 앱 및 전국 원본을 다운로드하여 실행하는 경로는 검증하지 못했다. 기존 앱에서 보이는 지역 수(35,538)와 CSV 행 수(35,585)는 다르므로 임의로 제거하지 않는다. 기존 필터/중복 제거 사유를 확인할 것. 대표 좌표는 실제 도심이나 시청 위치와 다를 수 있다. 미국 샌프란시스코 등 해상 영역 포함 행정구역은 도심 날씨와 대표 좌표가 다를 가능성이 있으나 이번 작업에서 좌표 변경은 하지 않았다.
