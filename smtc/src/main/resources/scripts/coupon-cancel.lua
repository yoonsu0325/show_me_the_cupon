-- 쿠폰 선점 취소: 유저셋 제거 + 재고 복구 (원자적, 멱등)
-- KEYS[1] = coupon:{eventId}:remaining-stock
-- KEYS[2] = coupon:{eventId}:users
-- ARGV[1] = userId
-- return  1 : 취소 성공 (재고 1 복구)
--         0 : 선점 내역 없음 (이미 취소됐거나 선점한 적 없음 → 재고 복구하지 않음)

if redis.call('SREM', KEYS[2], ARGV[1]) == 0 then
    return 0
end

-- 재고 키가 만료/삭제된 경우 새 키를 만들지 않는다.
if redis.call('EXISTS', KEYS[1]) == 1 then
    redis.call('INCR', KEYS[1])
end
return 1
