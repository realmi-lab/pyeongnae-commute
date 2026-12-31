# 평내 출퇴근시간 (CommuteTimeApp)

네이버 클라우드 플랫폼(NCP) **Maps Directions 5 API**를 사용해 출근·퇴근 실시간 자동차 소요시간을 확인하고, 정시 알림 및 원터치 새로고침 홈 화면 위젯을 제공하는 안드로이드 네이티브(Kotlin) 앱입니다.

## 주요 기능

- **출근 / 퇴근 상단 탭 분리**
  - 출근: 평내1차 대주파크빌 → 강변역 테크노마트
  - 퇴근: 강변역 테크노마트 → 평내1차 대주파크빌
  - 경로 옵션 지원: `실시간 최적` / `빠른길` / `편한길` / `무료 우선`
- **보라색 심플 위젯 8종 (출근 4종 + 퇴근 4종)**
  - 미니(2×1) · 빅넘버(2×2) · 한줄(4×1) · 카드(4×2)
  - 위젯 어디든 터치하면 앱을 열지 않고 즉시 실시간 소요시간을 새로고침
- **10분 / 20분 / 30분 간격 자동갱신 & 자동 종료 시간대**
  - 간격 버튼 클릭 시 해당 시점 기준 간격 타임라인 즉시 표시 및 백그라운드 자동갱신
  - 특정 시간대 자동 종료 설정 지원 (출근 기본: 오후 12:00 ~ 오전 5:00 중지 / 퇴근 기본: 오후 10:00 ~ 오후 4:00 중지)
- **정시 푸시 알림 & 날짜별 기록**
  - 출근 기본 `07:00 / 07:30 / 07:40`, 퇴근 기본 `18:00 / 18:30 / 19:00` (칩 길게 눌러 시간 수정 가능)
  - 주말(토·일) 포함 ON/OFF 스위치 및 재부팅 후 알람 자동 복구

## 미리보기

![위젯 미리보기](widget_preview.png)

![앱 화면 미리보기](app_preview.png)

## 빌드 방법

1. [네이버 클라우드 플랫폼 콘솔](https://console.ncloud.com) → `Services > Application Services > Maps`에서 Application 등록 (`Directions 5` 선택) 후 `Client ID`, `Client Secret` 발급
2. `secrets.properties.example`을 복사해 `secrets.properties` 생성 후 키 입력 *(또는 앱 설치 후 `⚙ 설정`에서 직접 입력 가능)*:
   ```properties
   NCP_CLIENT_ID=your_client_id
   NCP_CLIENT_SECRET=your_client_secret
   ```
3. JDK 17 및 Android SDK 35 환경에서 빌드:
   ```bash
   ./gradlew assembleRelease
   ```
   생성된 APK: `app/build/outputs/apk/release/app-release.apk`
