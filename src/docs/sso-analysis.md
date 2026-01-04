# [기술 문서] Kopring Authorization Server 기반 SSO 시스템 구축 가이드

## 0. 용어

- PKCE(Proof Key for Code Exchange)

## 1. 개요(Overview)

본 문서는 사내 계열사 및 서비스 통합 로그인을 위한 SSO(Single Sign-On) 시스템 구축 전략을 기술한다.
Spring Authorization Server를 사용하여 표준 OAuth 2.1 / OIDC 프로토콜을 준수하는 중앙 인증 서버를 구축하는 것을 목표로 한다.

### 1.1 아키텍처 및 역할 분담

- Authorization Server

  - 사용자 신원 확인(로그인) 및 Access Token(JWT) 발급.
  - 사용자 계정 및 권한 관리.

- Resource Server

  - 실제 비즈니스 로직 및 데이터를 보유한 API 서버.
  - Auth Server의 **공개키(Public Key)**를 통해 토큰 유효성 검증.

- Client
  - 웹(React/Vue), 모바일 앱, 백엔드 서버 등 서비스를 이용하는 주체.
  - Auth Server로부터 토큰을 받아 Resource Server에 제출.

---

## 2.Authorization Server 구축 전략

1. SecurityFilterChain 설정 (SecurityConfig)

- Protocol Chain (@Order(1)): 토큰 발급(/oauth2/token), 인가(/oauth2/authorize) 등 OAuth2 프로토콜 요청 처리.
- Default Chain (@Order(2)): 일반 사용자 로그인 화면 및 세션 처리 (formLogin 사용)

2. 서명 키 관리 (JWKSource)

- 역할: JWT 서명(Signing)에 사용할 RSA KeyPair 생성 및 관리.
- Prod vs Dev: 서버 재시작 시 기존 토큰 무효화되지 않도록, Key를 고정하여 사용

3. 클라이언트 관리 (RegisteredClientRepository)

- 각 Client별로 ClientId, RedirectUrl, Scope 등을 사전에 정의하여 등록

---

## 3. UI/UX 전략

**Thymeleaf vs React** => Thymeleaf 우세

1. 보안 통합의 용이성

- Spring Security의 CSRF 토큰 보호, 에러 메시지 처리, 세션 관리 기능이 SSR 환경에 최적화

2. 개발 생산성 및 복잡도 감소

- 로그인 페이지는 사용자가 잠시 머물다 가는 곳(Transient)임.
- React 도입 시 CORS 설정, 별도 빌드 파이프라인, 상태 관리 등 오버엔지니어링 가능성...

3. 프로토콜 호환성:

- OAuth2 인증 과정은 Form Post와 Redirect 기반으로 동작하므로, 전통적인 HTML Form 방식이 적합

=> SSO 인증 서버 화면은 디자인 통일성만 맞춘 HTML/CSS로 가볍게 가져가는 것은 Best Practice...

---

## JWT (JSON Web Token)

Authorization Code Grant 방식을 채택한다.

1. 로그인 요청: 사용자가 Auth Server에서 인증 성공.
2. Code 발급: 브라우저를 통해 Client에게 임시 Authorization Code 전달 (Access Token을 바로 주지 않음 -> 브라우저 상에서 토큰 탈취 방지 및 Client 서버와의 세션 매핑을 위함.)
3. Token 교환: Cient 서버가 백채널(Back-Channel) 통신으로 Access Token(JWT) 취득.

```
OAuth 2.0 표준에 따라 정해진 필수 파라미터 5가지를 묶어서 Auth Server(/oauth2/token)에 보낸다.
[필수 파라미터 5가지]
1. grant_type: "authorization_code" (Fixed)
2. code: "a1b2c3..." (Authorization Code)
3. redirect_uri: "http://client/callback" (Callback Url)
4. client_id: "shopping-app" (ID)
5. client_secret: "secret123" (Password)
```

| 컬럼명            | ① 사내 어드민 (Web)                 | ② 쇼핑몰 앱 (Mobile App)      |
| :---------------- | :---------------------------------- | :---------------------------- |
| **id**            | `uuid-1`                            | `uuid-2`                      |
| **client_id**     | `admin-web-service`                 | `shopping-mobile-app`         |
| **client_secret** | `{bcrypt}$2a$10$Xw...` (암호화됨)   | `NULL` (비밀번호 없음)        |
| **auth_method**   | `client_secret_basic`               | `none`                        |
| **redirect_uris** | `https://admin.corp.com/...`        | `com.shopping.app://callback` |
| **scopes**        | openid, profile, read, write, admin | openid, profile               |
| **require_pkce**  | false (선택 사항)                   | true (필수)                   |
| **Access Token**  | 30분 (보안 중요)                    | 1시간                         |
| **Refresh Token** | 24시간 (출근~퇴근)                  | 30일 (로그인 유지 중요)       |

---

```mermaid
sequenceDiagram
    autonumber
    actor User as 👤 사용자
    participant Client as 🖥️ Client (Web/App)
    participant Res as 🏢 Resource Server<br/>(계열사 API)
    participant Auth as 🛡️ Auth Server
    participant Redis as ⚡ Redis (Cache)
    participant DB as 💾 Database (RDB)

    %% ============================================================
    %% 1단계: 로그인 및 인가 코드 요청
    %% ============================================================
    note over User, DB: 1단계: 로그인 및 인가 코드 요청 (SSO 시작)

    User->>Client: 로그인 버튼 클릭

    note right of Client: 💡 scope에 'openid' 필수<br/>💡 code_challenge 필수 (Web/App 공통)
    Client->>Auth: GET /oauth2/authorize<br/>(client_id, redirect_uri, code_challenge, scope="openid profile")

    activate Auth
    Auth->>DB: SELECT * FROM oauth2_registered_client<br/>WHERE client_id = ?
    DB-->>Auth: Client 정보 반환 (Redirect URI 검증)

    Auth-->>User: 로그인 페이지 노출
    deactivate Auth

    User->>Auth: POST /login (ID, PW 입력)
    activate Auth
    Auth->>DB: 사용자 계정 확인 (Users Table)
    DB-->>Auth: 인증 성공

    note right of Auth: [Redis 활용 1: 쓰기]

    Auth->>Redis: SET oauth2_auth:{code} <br/>(Code, PKCE Challenge, User정보)<br/>TTL: 5분
    note right of Redis: DB 대신 Redis에<br/>임시 코드 저장 (속도 ↑)

    Auth-->>Client: 302 Redirect (Location: /callback?code=a1b2c3...)
    deactivate Auth

    %% ============================================================
    %% 2단계: 토큰 교환
    %% ============================================================
    note over User, DB: 2단계: 토큰 교환 (Access Token + ID Token)

    alt 11-1. 웹 (Web)인 경우: Secret + PKCE (이중 보안 🛡️)
        Client->>Auth: POST /oauth2/token
        Note right of Client: 1. grant_type="authorization_code"<br/>2. code="a1b2c3..."<br/>3. redirect_uri="..."<br/>4. client_id="web"<br/>5. client_secret="secret" (필수 🔑)<br/>6. code_verifier="banana" (필수 🧩)

        Auth->>DB: SELECT Client Secret FROM DB
        note right of Auth: ✅ 1차: Client Secret 신원 확인

    else 11-2. 모바일 (App)인 경우: PKCE Only
        Client->>Auth: POST /oauth2/token
        Note right of Client: 1. grant_type="authorization_code"<br/>2. code="z9y8x7..."<br/>3. redirect_uri="..."<br/>4. client_id="app"<br/>5. code_verifier="banana" (필수 🧩)

        note right of Auth: ⚠️ Secret 검증 생략 (Public Client)
    end

    activate Auth

    note right of Auth: [Redis 활용 2: 읽기]

    Auth->>Redis: GET oauth2_auth:{code}
    Redis-->>Auth: 저장된 Code & Challenge 반환

    note right of Auth: ✅ 2차: PKCE 검증 (Web/App 공통)<br/>(Verifier <-> Challenge 일치 확인)

    note right of Auth: [모든 검증 통과 -> 토큰 2개 생성]

    Auth->>Auth: 1. JWT Access Token 생성 (열쇠)<br/>2. JWT ID Token 생성 (신분증)

    Auth->>Redis: DEL oauth2_auth:{code}<br/>(코드 재사용 방지 삭제)

    Auth->>Redis: SET oauth2_access_token:{token}<br/>(Access/Refresh Token 상태 저장)<br/>TTL: 토큰 만료시간

    Auth-->>Client: 200 OK<br/>{ access_token: "eyJ...", id_token: "eyJ...", ... }
    deactivate Auth

    %% ============================================================
    %% 3단계: SSO 처리 및 서비스 이용
    %% ============================================================
    note over User, DB: 3단계: UI 갱신 및 API 서비스 이용

    rect rgb(240, 248, 255)
        note right of Client: ⚡ [Fast Path] ID Token 활용
        Client->>Client: ID Token 디코딩 (Base64) -> 사용자 정보 추출
        Client->>User: "User님 환영합니다!" (API 호출 없이 즉시 표시)
    end

    note right of Client: 🐢 [Business Path] Access Token 활용
    Client->>Res: GET /api/orders<br/>(Header: Authorization Bearer access_token)
    activate Res

    note right of Res: [Stateless 검증 시작]

    opt JWK(공개키)가 메모리에 없을 때 (최초 1회)
        Res->>Auth: GET /.well-known/jwks.json
        Auth-->>Res: JWK Set (Public Key) 반환
        Res->>Res: 공개키 캐싱 (메모리 저장)
    end

    Res->>Res: 1. RSA 서명(Signature) 검증 (with Public Key)<br/>2. 만료시간(exp) & 권한(scope) 확인

    alt 토큰이 유효함
        Res->>DB: 비즈니스 데이터 조회 (예: 주문 테이블)
        DB-->>Res: 데이터 반환
        Res-->>Client: 200 OK (주문 내역 JSON)
    else 토큰이 유효하지 않음
        Res-->>Client: 401 Unauthorized
    end
    deactivate Res

    Client->>User: 주문 내역 화면 표시
```
