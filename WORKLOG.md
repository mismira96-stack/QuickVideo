# QuickCut worklog

## 2026-11-27 — 1.0.5 / code 6 Play Store Alpha 출시 제출 완료

- 상세 릴리스 문서: [docs/releases/1.0.5.md](docs/releases/1.0.5.md)
- **`처음부터`**: 앞부분이 잘려 있을 때 누르면 `trimStartMs = 0L`로 복원하면서 재생선과 프리뷰를 클립 맨 처음(`00:00`)으로 즉시 이동해 복원된 앞 구간을 바로 보거나 재생(`▶`)할 수 있도록 수정.
- **`끝까지`**: `여기까지`로 뒷부분을 자르고 추출한 뒤 누르면 `trimEndMs = sourceDurationMs`로 뒷부분을 다시 붙이면서 재생선을 자른 이음새 지점에 그대로 유지해 바로 `여기부터`로 다음 구간 편집을 이어갈 수 있도록 반영.
- Google Drive 최신 APK(`SHA-256: 4E2F491A...`) 갱신 및 `QuickCut-1.0.5-code6-release.aab`(`SHA-256: 33197C14...`) 서명·Play Store `alpha` 트랙 `status: completed` 커밋 완료.

## 2026-11-23 — 최신 1.0.3 / code 4

[현재 worklog](WORKLOG_2026-11-23.md): 폰에서 사용 중이던 것은 Play 1.0.1(code 2)이었음. anti 보완·새 아이콘·파랑/시안 팔레트를 포함한 1.0.3 **퀵컷 테스트**를 실기기에 설치하고 동기화 폴더의 최신 APK를 교체함. JVM 13개 및 실제 Samsung 단말의 pan/선택/저장·회전·반전 비교 PASS. 사용자 직접 확인 후 Play 배포 예정.

## 2026-11-22 — 1.0.2 작업본 / anti 리뷰 대기

당일 공유 기록은 [WORKLOG_2026-11-22.md](WORKLOG_2026-11-22.md), 상세 변경 이유·승인 범위·검증과 남은 확인 사항은 [GUI·위치 이동 worklog](docs/WORKLOG-2026-11-22-GUI.md)를 읽어 주세요.

- 1.0.1(code 2)은 기존 Play Alpha 제출본. 현재 코드는 다음 후보 1.0.2(code 3)이며 추가 배포 전입니다.
- 영상 위치 이동과 저장 좌표 일치, 선택/삭제/Undo 동기화, 기존 배치 유지 GUI 정돈, 저장 3단계 공통 스타일, 실패 출력 정리 작업.
- 테스트: `./gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease`.
- Android 검증 runner: `com.photolab.quickvideo.debug.test/com.quickvideo.app.EditorReviewInstrumentation`.
- `-e fixture true` 인수를 주면 AndroidTest APK에만 포함한 합성 540×960/12초 영상으로 분할/삭제/Undo, 실패·취소 정리, 확대·이동 저장 프레임 비교를 실행합니다. `sourceUri` 인수도 지원하지만 일반 사용자 영상에는 고정된 fixture 설정을 사용하지 마세요.
- 실기기에서 확인 후 출시하는 사용자 지시를 유지합니다. 완료된 테스트 범위와 미검증 사항은 상세 worklog에 기록합니다.
