# QuickCut worklog

## 2026-12-04 — 1.0.8 / code 9 Play Store Alpha 출시 제출 완료

- 상세 릴리스 문서: [docs/releases/1.0.8.md](docs/releases/1.0.8.md), [블러 타임바 간소화 기록](WORKLOG_2026-12-04_BLUR_COMPACT.md).
- 왼쪽 왜곡 버튼 한 번으로 블러 즉시 추가. 큰 하단 패널·종류 선택·별도 ＋ 단계 제거. 타임바에서 선택/삭제/구간 조절, 바로 아래 44dp 강도 한 줄 유지.
- `testDebugUnitTest`, `testReleaseUnitTest`, `lintVitalRelease`, `bundleRelease` 통과 및 `QuickCut-1.0.8-code9-release.aab`(`SHA-256: 971FF4F1...`) 서명 후 Play Store `alpha` 트랙 `status: completed` 커밋 완료 (Edit ID `15886973180913261836`, `changesNotSentForReview: false`).
- Drive 최신본 `QuickCut-1.0.8-code9-blur-compact-20261204.apk`, SHA-256 `F0338A46...`.

## 2026-12-04 — Codex 후속 검토 / 1.0.7 review2

- 안티의 1.0.7 마무리를 포함한 최신 코드를 확인. [전체 GUI·글자 검토 및 우선순위](REVIEW_QUICKCUT_1.0.7_GUI_2026-12-04.md), [100% 캡처](docs/reviews/quickcut-1.0.7/font100/), [130% 캡처](docs/reviews/quickcut-1.0.7/font130/).
- 영상 배지가 `1 블러`, 아래 목록이 `2 블러`로 표시되던 번호 불일치만 추가 수정. 기존 기능·배치·인코딩 로직 유지.
- JVM 18개/빌드 및 preview E2E 재확인. 초기 미리보기 표시 지연은 에뮬레이터 관찰이 남아 있어 폰 확인 필요. 전면 글자/레이아웃 변경은 적용하지 않고 제안으로 분리.
- Drive 최신 APK를 `QuickCut-1.0.7-code8-vllo-distortion-review2-20261204.apk`로 갱신. SHA-256 `E1EDF38A...`. 실기기 확인 전 Play 미제출.

## 2026-12-04 — 1.0.7 / code 8 VLLO 스타일 왜곡(모자이크·블러) UI 마무리

- [상세 구현·검증·버그 수정 기록](WORKLOG_2026-12-03.md).
- Codex 작업 이어받아 마무리: 타임라인 직하단 전용 `왜곡/모자이크` 트랙 행(비겹침 단일 행 팩킹, 모자이크 파랑/블러 보라 구분, 선택 시 흰 테두리·좌우 `< >` 핸들, 연속 재생선), 모자이크+2-pass 가우시안 블러+강도(1~100%), 미리보기 4모서리 리사이즈 핸들, 파랑 `완료` 버튼 및 큰 글씨 대응 여백 정리.
- 스크린샷 픽셀 검사 중 발견한 일시정지 Undo 직후 `FALLBACK` 고정 레이스 컨디션(`MosaicPreviewState` 재생 스레드 타임라인 동기화 + 자동 재렌더) 수정 및 모자이크+블러 프리뷰/추출 E2E 통과.
- Google Drive `퀵비디오-latest.apk` / `QuickCut-1.0.7-code8-vllo-distortion-20261204.apk` (`SHA-256: F40AC2C7...`) 업로드 완료. 실기기 확인 전 Play 출시하지 않음.

## 2026-12-04 — 1.0.6 / code 7 구간 모자이크 확인용

- [모자이크 구현·anti 리뷰 반영·검증 기록](WORKLOG_2026-12-03.md).
- 여러 개의 시간 구간, 영상 위 영역 이동/크기 조절, 시작/끝·직접 시간 입력, 구간 삭제·Undo, GPU 미리보기/저장 적용.
- 기존 하단 도구 배치 및 편집 정책 유지. 앱 기본 파랑/시안 스타일 유지.
- 사용자 요청에 따라 Drive로 **퀵컷 테스트** APK 전달. 사용자 실기기 확인 전 Play 출시하지 않음.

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
