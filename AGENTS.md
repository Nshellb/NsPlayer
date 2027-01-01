# 프로젝트 작업 원칙

- 사용자가 명시적으로 요청하기 전까지 빌드 및 빌드 테스트를 실행하지 않는다.
- 커밋 후 원격 저장소에 push할 때 커밋 메시지는 한국어로 작성한다.
- 버전업 완료 응답에는 [RELEASE_GUIDE.md](RELEASE_GUIDE.md)에 따른 한 줄짜리 복사용 PowerShell 배포 빌드 명령과 한영 출시 노트를 항상 포함한다.

## 작업별 참고 문서

현재 작업에 해당하는 문서만 읽어 적용하고, 사용자에게도 필요한 내용을 안내한다.

| 작업 | 참고 문서 |
|---|---|
| 공통·광고 소스 변경, 브랜치 관리 | [DEVELOPMENT.md](DEVELOPMENT.md) |
| 버전 또는 빌드 번호 변경, 출시 노트 작성, 버전 변경 커밋 | [RELEASE_GUIDE.md](RELEASE_GUIDE.md) |
| 빌드, 테스트, 서명, 배포 및 명령 안내 | [BUILD_GUIDE.md](BUILD_GUIDE.md) |
| 이전 출시 노트 확인 | [RELEASE_NOTES.md](RELEASE_NOTES.md) |
| 재생 기능 및 성능 설계 참고 | [PLAYBACK_DESIGN.md](PLAYBACK_DESIGN.md), [PERFORMANCE.md](PERFORMANCE.md) |
