# AA_NAVI (시험용)

Android Auto 연결 직후 AA 화면에 목적지 추천 팝업을 띄우고, 탭 한 번으로 TMAP·네이버 지도 안내를 시작하는 앱의 실현 가능성 시험판. 결과만 설계에 반영하고 이 코드는 버린다.

## 설치

1. [최신 릴리스](https://github.com/Leepy0/AA_NAVI/releases/latest)의 `AA_NAVI.apk`를 휴대폰에 설치. 로컬 디버그 빌드는 서명이 달라 자동 업데이트를 받을 수 없다.
2. Android Auto 설정 → 버전 항목 10번 탭 → 개발자 설정 → **알 수 없는 출처** 켜기.
3. 휴대폰에서 앱을 한 번 열고 알림 권한 허용. 앱 프로세스가 살아 있어야 연결을 감지한다.

### Google Play 내부 테스트

실차의 차 화면 기능은 Google Play로 설치한 앱에서만 허용된다([Android 문서](https://developer.android.com/training/cars/testing)). Play에는 자체 업데이트를 뺀 `play` 빌드를 올린다.

1. Actions 실행 결과의 `AA_NAVI-play-<커밋>` 아티팩트를 받아 압축을 풀면 `.aab`가 나온다. 로컬 빌드는 `./gradlew :app:bundlePlayRelease`.
2. Play Console의 내부 테스트 트랙에 `.aab`를 올린다. 올릴 때마다 `versionName`이 이전보다 높아야 한다.
3. GitHub에서 받은 앱은 서명이 달라 덮어쓸 수 없다. 먼저 삭제한 뒤 Play 테스트 링크로 설치한다.

## 시험 항목

| # | 어디서 | 무엇을 | 확인할 것 |
|---|--------|--------|-----------|
| 1 | 휴대폰 화면 | `TMAP rGoX` / `TMAP goalx` / `네이버 nmap` 버튼 (AA 연결 상태) | AA 화면에 확인 없이 안내가 바로 뜨는가 |
| 2 | AA 연결 순간 | 자동 heads-up 팝업 | 팝업이 뜨는가, 얼마나 가리는가, 버튼이 보이는가 |
| 3 | 팝업 본문 탭 | `ACTION_NAVIGATE geo:` | 마지막에 쓴 내비가 받아 바로 안내하는가 (TMAP, 네이버 각각 먼저 한 번 실행해 두고 시험) |
| 4 | 팝업 `TMAP(폰)` 버튼 | 휴대폰 Activity가 `tmap://` 호출 | 백그라운드 실행 차단 없이 열리는가 |
| 5 | 팝업 `TMAP(차앱)` 버튼 | 이 앱 차 화면을 연 뒤 `tmap://` 호출 | 4와 비교 |
| 6 | AA 앱 목록 → AA 내비 시험 | 목록의 각 줄 | 3~5를 팝업 없이 반복 |

결과는 휴대폰 앱 화면 아래 기록과 `adb logcat -s AANAVI`에 남는다.

## 자동 업데이트

- `version.properties`의 `versionName`을 올려 main에 push하면 CI(`.github/workflows/android.yml`)가 `vX.Y.Z` 릴리스를 만든다. 자산은 `AA_NAVI.apk`, `.sha256`, `AA_NAVI.json`.
- 앱은 열 때마다 `releases/latest/download/AA_NAVI.json`을 확인해 새 버전이면 묻고, SHA-256이 맞을 때만 시스템 설치 화면을 연다.
- 서명 키는 저장소 밖에 있다. CI는 Secrets `AA_NAVI_KEYSTORE_BASE64`, `AA_NAVI_KEYSTORE_PASSWORD`를 쓴다. 키를 잃으면 설치본을 업데이트할 수 없으니 백업한다.
