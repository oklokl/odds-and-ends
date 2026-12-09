# WWeather 일본·미국 검색 통합 패키지

이 ZIP 하나로 기존 미국 검색 개선 ZIP을 대체할 수 있습니다. MD 파일 위치에 압축을 풀고 IMPLEMENTATION_PROMPT.md를 제미나이에게 전달하세요. 기존 한국 CSV 및 기존 설정을 유지합니다. 앱에는 CSV만 옮기고, 설명서·Python 프로그램은 개발용으로만 보관합니다.

## 파일 구성 및 완료 상태

| 파일 | 용도 |
|---|---|
| japan_regions_prefkana.csv | 기존 1,916개 일본 시구정촌 CSV. 이번 업로드와 바이트 동일. |
| japan_postal_codes.csv | 일본우편 주소 + GeoNames 좌표 및 일부 지자체 대표 좌표를 결합한 전국 주소 우편번호 데이터. |
| usa_all_2026.csv | 이전 미국 개선 CSV 그대로. 기존 35,585개 행, 확인된 인구 38개, 별칭 및 검색 우선순위. |
| build_full_usa.py | 미국 전국 인구·ZCTA 데이터 생성용 선택적 PC 프로그램. 앱에 넣지 않음. |
| README_USA_DATA.md | 미국 데이터 출처, 생성 방법 및 제한사항. |
| GeoNames_JP_README.txt | 첨부 JP.zip의 원본 라이선스/데이터 설명. |
| stats.json | 일본 데이터 검사 집계. |
| IMPLEMENTATION_PROMPT.md | 한국·일본·미국 통합 구현 지시. |

## 일본 우편번호 CSV 구조

UTF-8 (BOM 없음), 쉼표 구분, 첫 줄 헤더, 표준 CSV 인용 규칙. 모든 코드 값은 문자열로 처리하세요. 일반 지역 CSV와 별도 파일로 관리합니다.

| 열 | 의미 |
|---|---|
| country_code | JP |
| postal_code | 7자리 우편번호, 하이픈 없음. 선행 0 보존. |
| municipality_code | 일본우편 5자리 전국 지방공공단체 코드. 기존 lgcode 6자리의 앞 5자리와 대응. |
| pref / prefkana | 공식 도도부현명 / 히라가나 |
| city / citykana | 공식 시구정촌명 / 히라가나(군·섬 명칭을 포함할 수 있음) |
| town / townkana | 공식 동네명 / 히라가나. 같은 우편번호와 지자체에 여러 동네가 있으면 `|`로 연결(같은 순서). |
| latitude / longitude | 대표 GPS 좌표. 정보 없으면 공란. |
| coordinate_source | geonames_postal, municipality_representative, unavailable |
| coordinate_reason | postal_match, no_geonames_coordinate, shared_postal_code, conflicting_geonames_coordinates |
| geonames_accuracy | GeoNames 원본의 정확도 코드. 미제공/일치하지 않으면 공란. |

행의 고유 키는 postal_code + municipality_code입니다. 우편번호만으로 행을 덮어쓰면 안 됩니다. 134개 우편번호가 여러 지자체에 걸칩니다. `以下に掲載がない場合` 등은 일본우편 원본의 특수 표기이며, 실제 동네명처럼 강조하지 말고 지자체/우편번호를 표시하세요.

## 결합 방법 및 검증

- 일본우편 원본 124,531개 주소 행에서 고유 우편번호 120,725개를 모두 보존했습니다. 동일 우편번호+지자체에 속하는 여러 동네명과 읽기 표기를 합쳐 120,882개 검색 결과 행을 구성했습니다.
- GeoNames 원본의 유효 좌표를 7자리 우편번호로 결합하고, 47개 도도부현의 명칭 대응을 확인했습니다. 같은 도도부현의 좌표가 하나로 일치하고 해당 우편번호가 한 지자체에 속할 때 사용했습니다. 120,145행에 적용했습니다. GeoNames의 좌표는 근사값일 수 있으며, 원본 정확도 값이 비어 있는 경우도 많습니다. 실제 주소 측량이나 경계 검증은 수행하지 않았습니다.
- GeoNames 좌표 누락 435행, 여러 지자체에 걸친 우편번호 288행, 서로 다른 GeoNames 좌표 후보 11행은 기존 일본 CSV의 5자리 지자체 코드 및 명칭을 확인하여 지자체 대표 좌표(총 734행)를 적용했습니다. 앱에 '시·구·정·촌 대표 위치'라고 구분 표시하세요.
- 하마마쓰시의 4320000 (浜松市中央区, 浜松市浜名区, 浜松市天竜区) 3행은 기존 시구정촌 파일에 해당 현행 코드가 없어 좌표를 공란으로 유지했습니다. 이 번호는 주소 결과는 표시할 수 있지만 날씨 조회는 비활성화합니다. 기존 일본 시구정촌 데이터에 하마마쓰의 과거 구 데이터가 있는 점은 별도 갱신 과제이며, 이번에는 기존 저장 ID 보존을 위해 수정하지 않았습니다.
- GeoNames에만 있고 일본우편 주소 원본에 없는 22,287개 고유 코드는 제외했습니다. 사업소 개별 우편번호 등 모든 특수 우편번호를 지원한다는 의미는 아닙니다.
- 고유 우편번호 120,724개는 하나 이상의 좌표 결과를 갖고, 1개는 좌표 없음입니다. 선행 0 코드 14,081개 보존.
- 좌표 범위, 모든 공식 주소 우편번호 및 동네명 보존, 좌표 출처, 고유키, CSV 재파싱, 기존 일본·미국 CSV 동일성 및 ZIP 무결성을 검사했습니다. 실제 안드로이드 빌드 및 앱 동작은 검증하지 않았습니다.

## 미국 자료 상태

이전 개선 CSV의 인구 38개 및 별칭을 그대로 사용합니다. 전국 미국 우편번호 CSV와 전체 인구 자료는 아직 없습니다. 이전 ZIP의 2건짜리 SAMPLE CSV는 혼동 방지를 위해 이 ZIP에 포함하지 않았습니다. 전국 자료를 추가하려면 README_USA_DATA.md의 방법으로 PC에서 build_full_usa.py를 실행해야 합니다. 네트워크·원본 다운로드 및 실제 전국 자료에 대한 스크립트 실행은 검증되지 않았습니다. 공식 원본을 직접 다운로드해 지정하는 방법도 해당 문서에 있습니다. 전국 데이터가 없는 상태에서 미국 ZIP 검색이 지원된다고 표시하지 마세요.

## 출처 및 라이선스

- 일본우편: 住所の郵便番号（1レコード1行、UTF-8形式）. 사용자 제공 utf_ken_all.zip. https://www.post.japanpost.jp/service/search/zipcode/download/utf-zip.html ; 열 설명 https://www.post.japanpost.jp/service/search/zipcode/download/utf-readme.html
- GeoNames: 사용자 제공 JP.zip. https://download.geonames.org/export/zip/JP.zip ; 동봉된 원본 README의 CC BY 4.0 적용. https://creativecommons.org/licenses/by/4.0/ ; https://www.geonames.org/ . 변환 및 병합, 좌표 선택 및 일부 지자체 좌표 대체를 수행했습니다. 앱의 데이터 출처 화면에 GeoNames 링크, CC BY 4.0 및 가공 사실을 표시하세요. 원본은 정확성·완전성을 보증하지 않습니다.
- 기존 일본 시구정촌: 사용자 제공 japan_regions_prefkana(1).csv (code4fukui/localgovjp 기반, 기존 출처/CC0 안내 유지). https://github.com/code4fukui/localgovjp
- 미국: README_USA_DATA.md 참고.
