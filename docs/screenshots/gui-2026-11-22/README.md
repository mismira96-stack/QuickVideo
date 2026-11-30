# QuickCut 1.0.2 GUI 확인 자료

실제 Android API36 에뮬레이터, 1080×2400 / 480dpi / 360dp 폭. 합성 데모 및 그 저장본으로 검증했으며 개인 영상은 포함하지 않았습니다.

| 화면 | 글자 100% | 글자 130% |
|---|---|---|
| 편집 | [캡처](editor-font100.png) | [캡처](editor-font130.png) |
| 확대·위 이동 | [캡처](transform-pan-font100.png) | [캡처](transform-pan-font130.png) |
| 저장 설정 | [캡처](export-options-font100.png) | [캡처](export-options-font130.png) |
| 저장 진행 | [캡처](export-progress-font100.png) | [캡처](export-progress-font130.png) |
| 저장 완료 카드 | [카드](completion-font100.png) / [실행 화면](completion-live-font100.png) | [카드](completion-font130.png) |

완료 카드는 실제 저장 성공 URI와 파일명으로 프로덕션과 같은 다이얼로그를 렌더링한 것입니다. 진행창은 실제 저장 중에 촬영했습니다. 화면 크기에 따른 타이포그래피를 비교할 때 100%와 130%를 구분하세요.

- [100% 실제 Android 검증 결과](device-tests-font100.txt)
- [130% 실제 Android 검증 결과](device-tests-font130.txt)
- [JVM 테스트 요약](unit-test-summary.txt)
- [최종 빌드 결과](build-results.txt)
- [상세 worklog](../../WORKLOG-2026-11-22-GUI.md)

임의 각도·반전과 다양한 실제 원본, 실기기 디코더 및 YouTube 공유 수신까지 검증한 자료는 아닙니다.
