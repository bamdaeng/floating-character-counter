# 톡톡 카운터 (Floating Character Counter)

다른 앱 위에 귀여운 캐릭터 이미지를 띄워 두고, 드래그로 옮기거나 톡 눌러 숫자를 세는 안드로이드 Kotlin 앱입니다.
PC 없이 **GitHub Actions**만으로 설치용 APK를 자동으로 만들 수 있도록 설정되어 있습니다.

## 주요 기능

- **다른 앱 위에 순수 캐릭터만 표시**: X 버튼이나 숫자 배지 없이 귀여운 캐릭터만 화면에 떠 있습니다.
- **앱 안에서 캐릭터 이미지 변경**: 갤러리에서 원하는 사진·PNG 스티커를 골라 바로 바꿀 수 있고, 언제든 기본 캐릭터로 되돌릴 수 있습니다.
- **슬라이더 세부 조절**: 캐릭터 크기(`50~240dp`), 점프 주기(`끄기` / `1~20초`), 점프 높이(`5~60dp`), 쓰다듬기 흔들림 강도(`5°~35°`)를 슬라이더로 자유롭게 바꿀 수 있습니다.
- **랜덤 말풍선 대사**: 입력한 대사를 1분에 2번 랜덤한 타이밍에 캐릭터 위 말풍선으로 띄워 줍니다. (터치 방해 없음, 즉시 테스트 가능)
- **단색 앱 아이콘**: 홈 화면에서 깔끔하게 보이는 단색 아이콘을 사용합니다.
- **드래그 이동 & 위치 저장**: 한 방향으로 끌면 원하는 곳으로 옮겨지고 위치가 저장됩니다.
- **톡톡 애니메이션 & 숫자 저장**: 캐릭터를 터치하면 살짝 눌렸다 튕기며 숫자가 조용히 1 오르고 자동 저장됩니다. (저장된 숫자는 앱 화면에서 확인)
- **끄기 방법**: 앱 메인 화면의 **캐릭터 끄기** 버튼 또는 상단 알림의 **끄기** 버튼으로 언제든 끌 수 있습니다.

## APK 다운로드 & 설치 방법 (PC 없이 스마트폰에서)

1. GitHub 저장소의 **Actions** 탭을 엽니다.
2. 가장 위의 **Build Android APK** 실행 항목(초록색 체크 표시)을 누릅니다.
   - 만약 자동 실행 기록이 없다면 `Build Android APK` → **Run workflow** 버튼을 눌러 직접 실행하세요.
3. 맨 아래 **Artifacts** 섹션에서 **`toktok-counter-apk`** 를 눌러 ZIP 파일을 내려받습니다.
4. 스마트폰 파일 앱에서 ZIP 파일의 압축을 풀면 나오는 **`app-debug.apk`** 를 눌러 설치합니다.
   - 설치 시 "출처를 알 수 없는 앱" 경고가 나오면 **허용**해 주세요.
   - Play 프로텍트 확인 창이 뜨면 **무시하고 설치**를 선택하면 됩니다.

## 캐릭터 이미지 바꾸는 방법 (스마트폰에서도 가능!)

원하는 투명 배경 PNG 이미지를 아래 파일 이름으로 바꿔 덮어쓰기만 하면, GitHub Actions가 새 캐릭터로 APK를 다시 만들어 줍니다.

- 파일 위치: `app/src/main/res/drawable-nodpi/character_mascot.png`
- 권장 크기: 정사각형 투명 PNG (`512x512` 정도)

## 프로젝트 구조

```text
.github/workflows/build-apk.yml   # GitHub Actions APK 자동 빌드 설정
app/src/main/
├── AndroidManifest.xml           # 권한 및 서비스 등록
├── java/com/example/floatingcounter/
│   ├── MainActivity.kt           # 메인 화면 (권한, 숫자, 크기, 켜기/끄기)
│   ├── FloatingCharacterService.kt # 다른 앱 위 오버레이 & 터치/드래그/애니메이션
│   └── CounterPrefs.kt           # 숫자/위치/크기 자동 저장
└── res/
    ├── drawable-nodpi/character_mascot.png  # 플로팅 캐릭터 이미지
    ├── layout/overlay_character.xml         # 떠 있는 캐릭터 + 배지 + X 버튼 레이아웃
    └── layout/activity_main.xml             # 메인 화면 레이아웃
```
