# QuickCut GUI 1차 / 영상 위치 이동 — anti 리뷰용 worklog

## 승인된 범위

사용자: 확대 후 다리가 잘려 영상을 위로 옮기려 했으나 위치 이동이 없었음. 기존 확대·회전을 유지하며 위치 이동과 저장본 반영을 요청. GUI 리뷰의 1차 범위 승인 및 anti가 리뷰할 수 있도록 기록 요청.

- 기존 도구 10개 위치, 다크·블루, 타임라인 중심 구조 유지.
- 내부 드래그 위치 이동, 코너/두 손가락 확대·회전, 초기화/분할/Undo 반영.
- 아이콘·선택 경계·분할 강조, 처음/끝 보기 안내, 패널/저장 다이얼로그 정돈.
- 실패/취소 시 출력 정리 점검. 원본 변경 없음.
- 실기기 확인 전에 추가 Play 배포하지 않음. 현재 배포된 1.0.1과 이번 작업본을 구분할 것.

## 작업 시작 시 상태

HEAD와 작업 트리는 동일하지 않았음. README, app/build.gradle(1.0.1/code 2), EditorActivity, VlloTimelineView, values-en/strings.xml, privacy-policy 및 docs/releases/1.0.1.md는 앞선 사용자 승인 작업. 이를 보존하고 이어서 수정함. 이 worklog의 변경 범위와 기존 변경을 구분해 리뷰할 것.

## 구현 판단 / 주요 변경

- VideoClip.positionX/Y: 출력 캔버스 너비/높이에 대한 비율. 오른쪽/아래가 양수. ±1로 제한. 다른 변형 업데이트 시 보존하며 reset은 0. split의 copy로 두 클립 모두 보존.
- VlloTransformOverlayView: 내부 1손가락 pan, 실제 코너 hit-test만 회전/확대, 2손가락 기존 회전/확대. touch slop 이후 Undo 1회. pinch→한 손가락 전환 기준점을 재설정. 프레임은 실제 aspectContainer 경계 사용.
- EditorActivity: 미리보기 translation에 캔버스 비율 적용. 레이아웃 변경 시 재적용. 캔버스 밖 영상은 clipChildren으로 제한.
- ClipTransformGeometry: preview의 중심 기준 scale/mirror→clockwise rotate→translate를 Media3 y-up 정규화 좌표로 변환. 비정방형 캔버스의 회전 종횡비 보정.
- VideoExporter: Presentation으로 목표 캔버스에 FIT 후 고정 경계 MatrixTransformation 적용. 기존 ScaleAndRotateTransformation의 출력 경계 자동 확장으로 확대 구도가 다시 맞춰지는 문제를 피함. 원본 비율은 기존 computeOutputDimensions의 첫 클립 effectiveWidth/Height 기준(90도 회전 시 가로/세로 전환)을 보존하고 미리보기 캔버스도 여기에 맞춤. 여러 클립의 원본 비율이 다르더라도 프로젝트 캔버스는 첫 클립 기준. 회전/비율 조합은 실기기에서 특히 리뷰 필요.
- 선택: player transition 시 타임라인 선택 경계도 동기화. 단순 클립 탭은 기존 재생점으로 seek하지 않음. Undo는 clip 목록 외 선택 clip ID와 playhead를 함께 복원.
- EditorUi: 저장 카드 surface/raised/accent/text, 버튼 48dp/10dp 모서리, 카드 18dp 모서리, 화면 폭 제한 공통화.
- 저장 옵션: 원본 해상도 버튼에 추가 폭, 1줄 표시. 설정/진행/완료 통일, 완료의 영상 보기 주 버튼 + 공유/닫기 보조 버튼. 완료창은 ScrollView로 글자 확대 대응.
- saveToMediaStore: null output stream을 실패 처리, 복사/게시 실패 시 이번에 생성한 URI 삭제. transformer.start 예외도 임시 파일 정리 후 오류 콜백.

## 검증 (진행 중)

- 모델/정규화 좌표 테스트 추가: 이동 방향, 종횡비, 회전/반전, 분할 보존, 초기화, 범위 제한.
- JVM 테스트 12개(기존 7개+위치/좌표 5개) 통과. Debug 앱/AndroidTest APK 빌드 통과.
- 작업 중 기존 90도 회전 출력 크기 테스트가 잡은 회귀를 수정하여 기존 출력 크기를 보존함. 기존 테스트 기대값을 약화하지 않음.
- 기존 emulator-5584에서는 다른 앱 작업이 병행돼 검증을 중단하고 이번 앱 프로세스만 종료함. 해당 instrumentation 종료 결과는 검증 근거로 사용하지 않음.
- 별도 read-only Medium_Phone_API_36, emulator-5586을 이번 작업에서 생성. 다른 앱의 에뮬레이터는 종료/초기화하지 않음.
- Android API 36 별도 에뮬레이터, 360dp 폭, 글자 배율 100%에서 아래 instrumentation 검증 통과:
  - 내부 드래그로 -30% 이동해도 회전/배율 불변, 제스처당 Undo 경계 1회.
  - 실제 모서리 회전/크기, 두 손가락 핀치→한 손가락 전환 때 이동 점프 없음, 더블탭 초기화 콜백.
  - 위치 조정 후 분할 → 첫 클립 명시 선택 → 첫 클립 삭제 → Undo에서 두 클립 ID·이동 값·선택·4초 재생점 복원.
  - 처음/끝 보기 후 4초 재생점 유지.
  - 저장 즉시 취소 시 신규 cache 임시 파일 없음. 존재하지 않는 입력으로 갤러리 복사를 실패시키면 이번 MediaStore pending URI 정리. 입력 SHA-256 유지.
  - 실제 합성 영상 1.6배 확대/-15% 위 이동 MP4 저장. 디코딩한 저장 프레임(540×960)과 Canvas로 만든 기대 구도 비교: 평균 RGB 절대 오차 1.2228358477/255 (허용 25 미만). 압축·색공간 오차 허용, 이 시험은 임의 영상/모든 회전 조합의 완전 증명이 아님.
  - 실제 저장 성공 URI로 완료 다이얼로그 렌더링. completion-font100.png는 목업/가짜 저장 결과가 아님.
- 최종 Debug/AndroidTest/Release 빌드 통과. Release dex 파일의 Windows 일시 잠금으로 1회 실패했으나 같은 소스 재시도에서 통과. 마지막 전체 빌드도 통과.
- 100% 실제 편집/위치 조정/저장 옵션 캡처 확인. 라벨 접두어와 선택 태그 겹침을 발견해 수정하고 다시 캡처함.
- 글자 배율 130%에서도 `-e fixture true`로 전체 instrumentation 재실행: cleanup/gestures/selectionUndo/export/completion 모두 PASS, 프레임 오차 동일 1.2228358477. test APK 내 fixture로 외부 파일 의존 없이 재현됨.
- 100%와 130%의 실제 편집/변형 패널/저장 옵션/진행/완료 캡처 확인. 130%에서도 '원본 해상도' 한 줄 표시, 패널 조작과 완료의 영상 보기/공유/닫기 노출 확인.
- 수동 UI로 진행창의 저장 취소도 확인. 100% 수동 FHD 저장 흐름에서는 실제 저장 완료 창까지 도달한 추가 캡처(`completion-live-font100.png`)를 남김.
- 전용 emulator-5586은 캡처/검증 후 종료해 리소스를 반환. 기존 emulator-5584는 유지.

### 재현 방법

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease --console=plain
adb -s <device> install -r app/build/outputs/apk/debug/app-debug.apk
adb -s <device> install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s <device> shell am instrument -w -e fixture true com.photolab.quickvideo.debug.test/com.quickvideo.app.EditorReviewInstrumentation
```

- 성공은 instrumentation result 각 항목 PASS 및 `INSTRUMENTATION_CODE: -1`로 확인. instrumentation은 일반 JUnit runner가 아닌 이 앱 전용 runner임.
- `app/src/androidTest/assets/quickcut-review-source.mp4`: 기존 합성 데모, 31,404 bytes, SHA-256 `6CB9C42CBE464F471CEBA98317C9399BA7F10AAE3876111E216738EE0A72DABE`. 테스트 APK에만 포함, 배포 앱에 포함되지 않음.
- 완료창 PNG는 debug 앱 cache/completion-layout.png에 생성. `fixture` 없이 실행하면 제스처 시험과 UI fixture 완료창만 렌더링하며 실제 export 성공을 뜻하지 않음.
- 검증 로그/캡처: `docs/screenshots/gui-2026-11-22/`. 실기기 확인용 별도 debug 앱: `C:\work\releases\QuickVideo\QuickCut-1.0.2-GUI-position-review.apk`.
- 기존 Play 앱과 debug 앱 패키지는 다름. 기존 Play 앱을 제거하거나 덮어쓸 필요 없음.
- 실기기 확인용 APK SHA-256: `ED37CB6A2110EDCE11BBABC64AE3441F04C3E0360ED534323980525FC2E39D83` (빌드 출력과 배포용 복사본 일치).

### anti 원문 리뷰와의 대응

- `REVIEW_QUICKCUT_1.0.1_AND_TRANSFORM_2026-11-22.md`는 작업 중간의 정적 리뷰. 원문은 보존함.
- §3.1: Presentation 다음 MatrixTransformation 연결 완료.
- §3.2: aspectContainer 기준 translation 및 OnLayoutChangeListener 연결 완료.
- §3.3: 이동 가이드 중심, 내부 pan/코너 rotate-scale 분리 완료.
- §2.1: 회색 점선 보기 기준선 추가. 실제 파란 재생선과 별개.
- §2.2: 단순 탭에 seek=false, 재생 중이 아닌 playlist transition의 선택 덮어쓰기 방지, 삭제는 표시 중인 timeline 선택을 사용.
- 위치/확대의 실제 MP4 정합성은 위 fixture에서 통과. 임의 각도·반전·혼합 원본 비율·긴 실제 영상의 교차 검증까지 완료했다고 해석하지 말 것.

## anti 리뷰 집중점

1. Presentation → MatrixTransformation 합성 순서/클리핑과 TextureView 미리보기의 일치. 세로/가로/정방형, 다른 원본 크기의 여러 클립, 90°/임의 회전, 확대/반전/이동 조합.
2. 클립 명시 선택과 플레이어 현재 항목 전환 타이밍. 선택 경계/정보/삭제가 같은 clip ID인지, Undo 후 선택/시간 복원.
3. 손가락 수 변경/취소/더블탭 처리와 Undo 1회 생성 여부.
4. MediaStore 실패 시 이번 출력만 정리되는지. 원본 URI는 읽기 전용 입력.
5. 100%/130% 글자에서 원본 해상도, 변형 패널, 저장 완료 3개 버튼이 잘리지 않는지.

## 아직 확인하지 않은 것

- 물리 기기 미연결. 에뮬레이터 c2.goldfish.h264.decoder 오류를 앱 공통 오류로 단정하지 않음.
- 실제 긴 레슨 영상, 두 손가락 감각, 저장본 구도/화질, YouTube ACTION_SEND 수신은 실기기 확인 필요.
- 초기 0초에서 일시적인 검은 미리보기가 관찰되었으나 스크럽 후 정상 프레임을 캡처함. 새 API36에서 저장 비교가 통과한 사실과 초기 프레임/기존 API33 decoder 문제의 원인 규명은 구분하며, 실기기 재현 여부를 확인할 것.
- 스토어 이름은 다음 베타 제출 때 퀵컷/QuickCut 정합성 확인. 패키지/기존 테스트 그룹은 변경하지 않음.

## anti 후속 리뷰 링크 (2026-11-22)

- 상세 리뷰: [REVIEW_QUICKCUT_1.0.2_GUI_POSITION_2026-11-22.md](../REVIEW_QUICKCUT_1.0.2_GUI_POSITION_2026-11-22.md)
- 통합 워크로그: [WORKLOG_2026-11-22.md](../WORKLOG_2026-11-22.md) (5절 참조: 90° 회전 시 `effectiveWidth/Height` 스왑 + `Presentation(FIT)` 2중 축소 엣지케이스 등 3건 기록)
