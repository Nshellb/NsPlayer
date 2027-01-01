# NsPlayer 개발 가이드

## 1. Product Flavor 전환 배경

기존에는 `no-ads`에서 공통 기능을 개발하고 `ads`에 머지했다. 광고 코드와 공통 코드가 겹쳐 통합 시 `MainActivity.kt`, `build.gradle.kts`, `libs.versions.toml`, `strings.xml`에서 충돌이 발생했다. Product Flavor를 도입해 공통 기능을 한 번 개발하고 빌드 시 광고 포함 여부를 선택하도록 구성했다. 광고 SDK와 UMP 동의 기능은 `ads`에 분리되어 유지보수 비용과 기능 누락 가능성을 줄인다.

- 통합 커밋 `5f60ee1`는 기존 `no-ads`와 `ads` 양쪽 커밋 이력을 포함한다.
- 현재 통합 브랜치는 `product-flavors`이며, 기존 `no-ads`, `ads`, `main` 브랜치는 보존되어 있다.
- Product Flavor 구조의 정적 검토를 완료했으며 사용자가 두 버전의 동작을 확인했다. 배포용 AAB 생성과 서명 결과는 배포 작업에서 확인한다.

[Android Product Flavor 공식 문서](https://developer.android.com/build/build-variants)

## 2. 소스 구성 및 변경 위치

| 변경 내용 | 수정 위치 |
|---|---|
| 재생바, 제스처, 자막, 이어보기 | `app/src/main/java/com/nshell/nsplayer/ui/player/` |
| 동영상 목록, 검색, 파일 복사·이동·삭제·이름 변경 | `app/src/main/java/`의 관련 공통 코드 |
| 공통 화면 디자인과 다국어 문자열 | `app/src/main/res/` |
| 공통 권한과 앱 구성 | `app/src/main/AndroidManifest.xml` |
| 배너 광고, 광고 로딩과 수명주기, 개인정보 동의 | `app/src/ads/java/com/nshell/nsplayer/ads/` |
| 광고 레이아웃, 광고 ID, 광고 전용 문자열과 매니페스트 | `app/src/ads/res/`, `app/src/ads/AndroidManifest.xml` |
| 무광고판의 동작 | `app/src/noAds/java/com/nshell/nsplayer/ads/` |
| 공통 테스트 코드 | `app/src/test/`, `app/src/androidTest/` |
| 앱 버전과 공통 의존성 | `app/build.gradle.kts`, `gradle/libs.versions.toml` |

공통 Activity는 `configureBannerAds()`와 `configurePrivacyOptions()`를 호출하며 각 Flavor의 `FlavorAds.kt`가 구현을 제공한다. 광고용 영역은 기본적으로 숨겨져 있고, 무광고 구현은 빈 동작을 제공한다. 공통 함수의 이름이나 매개변수를 바꾸면 양쪽 구현을 함께 수정한다.

광고 SDK의 클래스와 광고 전용 리소스는 `app/src/ads`에 둔다. 광고 라이브러리는 `adsImplementation`, 공통 라이브러리는 `implementation`에 추가한다.

## 3. 브랜치 및 일상 개발 흐름

통합 내용을 `no-ads`에 반영하기 전까지 `product-flavors`에서 작업한다. 반영 이후에는 `no-ads`를 광고판과 무광고판의 공통 개발 브랜치로 사용하고 `ads`, `main`은 이전 이력을 보존한다.

공통 변경은 `app/src/main`에서 한 번 개발하고, 광고 전용 변경은 같은 브랜치의 `app/src/ads`에서 진행한다. 공통 코드 변경 시 두 Flavor의 동작과 인터페이스를 함께 고려한다.

## 4. 빌드와 배포

- 버전 변경 및 출시 노트는 [RELEASE_GUIDE.md](RELEASE_GUIDE.md)를 참고한다.
- 빌드, 검증, 서명 및 Play Console 등록은 [BUILD_GUIDE.md](BUILD_GUIDE.md)를 참고한다.
