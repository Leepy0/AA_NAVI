# AA_NAVI (시험용)

Android Auto 연결 직후 AA 화면에 목적지 추천 팝업을 띄우고, 탭 한 번으로 TMAP·네이버 지도 안내를 시작하는 앱의 실현 가능성 시험판. 결과만 설계에 반영하고 이 코드는 버린다.

## 설치

1. [최신 릴리스](https://github.com/Leepy0/AA_NAVI/releases/latest)의 `AA_NAVI.apk`를 휴대폰에 설치. 로컬 디버그 빌드는 서명이 달라 자동 업데이트를 받을 수 없다.
2. Android Auto 설정 → 버전 항목 10번 탭 → 개발자 설정 → **알 수 없는 출처** 켜기.
3. 휴대폰에서 앱을 한 번 열고 알림과 근처 기기 권한을 허용한 뒤 자주 가는 목적지를 추가. 앱이 꺼져 있으면 차 블루투스 연결을 신호로 깨어난다.

### Google Play 내부 테스트

실차의 차 화면 기능은 Google Play로 설치한 앱에서만 허용된다([Android 문서](https://developer.android.com/training/cars/testing)). Play에는 자체 업데이트를 뺀 `play` 빌드를 올린다.

1. Actions 실행 결과의 `AA_NAVI-play-<커밋>` 아티팩트를 받아 압축을 풀면 `.aab`가 나온다. 로컬 빌드는 `./gradlew :app:bundlePlayRelease`.
2. Play Console의 내부 테스트 트랙에 `.aab`를 올린다. 올릴 때마다 `versionName`이 이전보다 높아야 한다.
3. GitHub에서 받은 앱은 서명이 달라 덮어쓸 수 없다. 먼저 삭제한 뒤 Play 테스트 링크로 설치한다.

## 동작

- **추천:** 저장한 목적지를 이 앱으로 안내를 시작한 기록으로 정렬한다. 비슷한 시간대, 같은 평일/주말, 최근 기록일수록 앞에 온다. 마지막으로 간 곳은 지금 있는 곳일 수 있어 24시간 동안 맨 뒤로 보내고, 30분 안에 다시 연결되면 가던 곳으로 보고 맨 앞에 둔다. 기록은 휴대폰 안에만 저장한다.
- **안내 자동 시작:** 팝업이나 차 화면 목록에서 누르면 `ACTION_NAVIGATE geo:`로 차 화면의 내비(마지막에 쓴 내비)에 안내를 요청한다. `tmap://`, `nmap://` 호출은 목적지만 들어가고 시작을 따로 눌러야 해서 보조로만 남겼다.

## 시험 항목

| # | 어디서 | 무엇을 | 확인할 것 |
|---|--------|--------|-----------|
| 1 | 앱을 닫아 둔 채 AA 연결 | 자동 추천 팝업 | 팝업이 뜨는가, 버튼에 2·3순위가 보이는가 |
| 2 | 팝업 본문 탭 | 1순위 안내 요청 | 시작을 누르지 않아도 안내가 시작되는가 (TMAP, 네이버를 각각 먼저 한 번 열어 두고 시험) |
| 3 | AA 앱 목록 → AA 내비 시험 | 추천 목록의 각 줄 | 2와 같은가 |
| 4 | 목록의 `안내가 바로 시작되지 않으면` | 방식 1~3 | 자동 시작되는 방식이 있는가. 마지막에 누른 방식이 기본이 된다 |

결과는 휴대폰 앱 화면 아래 기록과 `adb logcat -s AANAVI`에 남는다.

## 자동 업데이트

- `version.properties`의 `versionName`을 올려 main에 push하면 CI(`.github/workflows/android.yml`)가 `vX.Y.Z` 릴리스를 만든다. 자산은 `AA_NAVI.apk`, `.sha256`, `AA_NAVI.json`.
- 앱은 열 때마다 `releases/latest/download/AA_NAVI.json`을 확인해 새 버전이면 묻고, SHA-256이 맞을 때만 시스템 설치 화면을 연다.
- 서명 키는 저장소 밖에 있다. CI는 Secrets `AA_NAVI_KEYSTORE_BASE64`, `AA_NAVI_KEYSTORE_PASSWORD`를 쓴다. 키를 잃으면 설치본을 업데이트할 수 없으니 백업한다.
