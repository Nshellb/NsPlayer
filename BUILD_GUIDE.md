# NsPlayer 빌드 및 배포 가이드

기본 배포 대상은 `adsRelease`(광고 포함)이며, 무광고 배포는 `noAdsRelease`를 선택한다. 버전 및 빌드 번호 변경과 출시 노트 작성은 [RELEASE_GUIDE.md](RELEASE_GUIDE.md)를 참고한다.

## 1. PowerShell에서 광고 포함 AAB 빌드

다음 한 줄을 PowerShell에 그대로 붙여 넣어 한 번에 실행한다. 프로젝트에서 현재 설정된 버전으로 광고 포함 배포용 AAB를 생성한다.

```powershell
Set-Location -LiteralPath 'C:\Users\user\AndroidStudioProjects\NsPlayer' -ErrorAction Stop; .\gradlew.bat :app:bundleAdsRelease; if ($LASTEXITCODE -eq 0) { $nsPlayerAabPath = (Resolve-Path 'app/build/outputs/bundle/adsRelease/app-ads-release.aab').Path; $nsPlayerAabPath; keytool -printcert -jarfile $nsPlayerAabPath | Select-String 'SHA1:' }
```

프로젝트 위치가 변경되면 `Set-Location` 경로를 실제 로컬 프로젝트 루트로 바꾼다. 빌드에 성공하면 AAB 경로와 서명 인증서의 SHA-1이 출력된다.

무광고판의 AAB 생성 명령은 프로젝트 루트에서 실행하는 `.\gradlew.bat :app:bundleNoAdsRelease`이다. 무광고판의 Play Console 배포에는 기존 업로드 키로 서명해야 한다.

| 배포용 Flavor | 예상 Gradle 출력 폴더 |
|---|---|
| `adsRelease` | `app/build/outputs/bundle/adsRelease/` |
| `noAdsRelease` | `app/build/outputs/bundle/noAdsRelease/` |

광고판은 `keystore.properties` 등 기존 로컬 설정에 유효한 릴리스 서명 정보가 있으면 해당 키로 자동 서명한다. 이를 확인할 수 없으면 Android Studio에서 기존 업로드 키를 선택해 서명한다. 키스토어와 비밀번호는 로컬에서 관리하며 AAB 파일은 Git으로 관리하지 않는다.

### Play Console 업로드 키 확인

이 앱의 Play Console에서 요구하는 업로드 인증서 SHA-1은 `B9:A0:87:23:63:B9:94:71:75:F2:7E:90:8E:24:83:AD:29:51:82:9D`이다. 이전에 배포용으로 생성한 AAB에서도 이 인증서가 확인되었다.

2026-12-31 확인 결과, 이전 광고판 서명 설정의 `nsplayer-release.jks`는 `AD:46…` 인증서를 사용한다. Android Studio에서 이전에 선택했던 업로드 키스토어는 `C:\Users\user\keystores\nsplayer-upload.jks`, 별칭은 `nsplayer-upload`이다. 다음 명령을 실행하고 해당 키스토어의 비밀번호를 입력해 인증서를 확인한다.

```powershell
keytool -list -v -keystore 'C:\Users\user\keystores\nsplayer-upload.jks' -alias nsplayer-upload
```

비밀번호 오류가 발생하면 업로드 키스토어를 생성할 때 사용했던 비밀번호를 확인한다. 현재 Gradle 자동 서명 설정의 비밀번호와 업로드 키 비밀번호가 다를 수 있다.

자동 서명용 `keystore.properties`에는 Play Console 업로드 인증서와 일치하는 키스토어 경로, 별칭, 스토어 비밀번호 및 키 비밀번호를 설정한다. 비밀번호는 로컬에서 입력한다. 새 AAB의 SHA-1이 위 업로드 인증서와 일치하는지 확인한 후 업로드한다.

## 2. Android Studio에서 서명된 AAB 생성

1. `File → Sync Project with Gradle Files`로 Gradle 설정을 동기화한다.
2. `Build → Generate Signed Bundle / APK` 메뉴를 열고 `Android App Bundle`을 선택한다.
3. 기존 앱의 업로드 키스토어와 Key alias를 선택하고 서명 정보를 입력한다.
4. Build Variant에서 `adsRelease`를 선택한다. 무광고 배포의 경우 `noAdsRelease`를 선택한다.
5. AAB를 생성하고 완료 알림 또는 지정한 출력 위치에서 파일을 확인한다.

[Android 앱 서명 공식 가이드](https://developer.android.com/studio/publish/app-signing)

## 3. 개발 및 검증용 Build Variant

Android Studio의 `View → Tool Windows → Build Variants`에서 원하는 버전을 선택한다.

| Build Variant | 용도 |
|---|---|
| `noAdsDebug` | 무광고판 개발 및 디버깅 |
| `adsDebug` | 광고판 개발 및 디버깅 |
| `noAdsRelease` | 무광고판 배포 및 배포 전 검증 |
| `adsRelease` | 광고판 배포 및 배포 전 검증 |

Debug 빌드는 소스 디버깅에 사용한다. Release 빌드는 R8 코드 최적화·난독화 및 리소스 축소가 적용되므로, 배포 전 기능 검증은 실제 배포할 Flavor의 Release 빌드에서 진행한다. 광고판은 `adsRelease` APK로 로컬에서 실행할 수 있으며, 최종 검증은 서명된 `adsRelease` AAB를 Play Console 테스트 트랙에 올려 Google Play에서 설치한 앱으로 진행한다.

테스트를 통과한 AAB는 같은 빌드 번호와 산출물을 사용해 다음 트랙으로 승격한다. 테스트 이후 소스나 빌드 설정이 변경된 경우 새 빌드 번호로 다시 검증한다. AAB와 해당 R8 매핑 파일(`app/build/outputs/mapping/adsRelease/mapping.txt`)을 함께 보관하면 배포 크래시를 역추적할 수 있다.

[Android 앱 최적화 및 Release 빌드 권장 사항](https://developer.android.com/topic/performance/app-optimization/enable-app-optimization)

검증 작업의 확인 항목

- 두 Flavor의 Gradle 동기화 및 Debug·Release 빌드
- 동영상 목록, 검색, 재생, 자막, 이어보기 및 파일 관리
- `noAds`의 배너·광고 개인정보 선택 화면 숨김과 광고 SDK 제외 여부
- `ads`의 동의 상태, 배너 표시 및 화면 전환 시 광고 수명주기
- 배포 파일의 기존 업로드 키 서명, R8·리소스 축소 적용 후 첫 실행 및 기존 버전에서 업데이트 후 실행
- Google Play 테스트 트랙에서 설치한 앱의 실행, 광고 초기화, 재생 및 화면 회전·PiP 동작
- 대량 동영상 선택·연속 재생, 화면 재생성 및 프로세스 재시작 후 재생목록 복원, 알림에서 재생 화면 열기

검증 결과는 실제 실행을 기준으로 기록한다.

## 4. Google Play Console 업로드

두 Flavor의 앱 ID는 `com.nshell.nsplayer`이다. 업로드 전 `app/build.gradle.kts`에서 버전과 빌드 번호를 확인하고, 새 AAB에 사용한 번호가 Play Console의 기존 번호와 중복되지 않도록 한다.

1. 기존 NsPlayer 앱에서 배포 대상 테스트 또는 프로덕션 트랙을 연다.
2. 새 출시 버전을 만들고 서명된 배포용 AAB를 업로드한다.
3. Play Console이 표시하는 앱 버전과 빌드 번호가 이번 변경과 일치하는지 확인한다.
4. [RELEASE_NOTES.md](RELEASE_NOTES.md)의 해당 버전 한국어·영어 출시 노트를 언어 태그와 함께 붙여 넣는다.
5. 검토 단계의 안내 및 오류를 확인한 후 저장하고 선택한 트랙의 출시 절차를 진행한다.

[Play Console 공식 출시 안내](https://support.google.com/googleplay/android-developer/answer/9859348?hl=ko)
