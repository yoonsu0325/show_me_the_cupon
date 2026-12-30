# Show Me The Coupon: 선착순 쿠폰 발급 시스템

대량의 동시 요청에도 **정해진 수량만, 한 사람에게 한 장씩** 발급하는 백엔드 서비스입니다.
DB 락에서 시작해 Redis 선점, RabbitMQ 비동기 처리로 단계적으로 개선했습니다.

## 기술 스택

Java 17, Spring Boot, Spring Data JPA, Spring Batch, MySQL, Redis(Lua), RabbitMQ, JUnit5, k6, Docker Compose

## 발급 흐름

```mermaid
flowchart LR
    U[사용자] --> API[API 서버]
    API -->|재고 선점| R[(Redis)]
    API -->|메시지 발행| Q[[RabbitMQ]]
    Q --> C[Consumer]
    C --> DB[(MySQL)]
    C -->|최종 실패| D[[DLQ]]
    D -->|선점 취소| R
```

## 핵심 설계

- **원자적 선점:** 중복·품절 확인과 재고 차감을 Lua 스크립트 하나로 처리
- **재시도와 DLQ:** 1·2·4초 간격으로 3회 재시도하고, 최종 실패한 메시지만 재고 보상
- **중복 발급 방어:** Consumer 멱등성 검사와 DB Unique 제약
- **만료 처리:** Spring Batch(`JpaCursorItemReader`, chunk 100)

## 성능 (k6, 요청 5,000건, 쿠폰 1,000개, 최대 500 VUs)

| 방식 | 평균 응답 | p95 | 처리량 |
|---|---|---|---|
| DB 락 | 91.36ms | 224ms | 2,931 req/s |
| Redis + RabbitMQ | 48.13ms | 129.73ms | 5,556 req/s |

비동기 방식의 수치는 접수 응답 기준입니다.

## 테스트

실제 MySQL, Redis, RabbitMQ에 연결한 통합 테스트입니다.

- 재고 100개에 500명이 요청해도 100건만 발급
- 같은 사용자의 동시 10회 요청은 1건만 발급
- 재시도 횟수와 간격, DLQ 전달 확인
- 만료 쿠폰만 상태 변경

## 실행 방법

MySQL에 `coupon_db`, `coupon_test_db`를 먼저 만듭니다.

```bash
cd smtc
docker compose up -d          # Redis, RabbitMQ
export DATABASE_PASSWORD=...  # 로컬 MySQL 비밀번호
./gradlew bootRun             # 실행
./gradlew test                # 테스트
```

## 개선 계획

- Redis 선점 내역과 DB 발급 내역을 대조해 불일치 복구
- Publisher Confirm으로 메시지 발행 확인
- Consumer 동시 처리 수를 부하 테스트로 조정
