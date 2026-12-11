-- 롤백 마커를 남기며 1회만 선점 취소 (원자적)
-- KEYS[1] = coupon:{eventId}:remaining-stock
-- KEYS[2] = coupon:{eventId}:users
-- KEYS[3] = coupon:{eventId}:rollback:{userId}
-- ARGV[1] = userId
-- ARGV[2] = 마커 TTL(초)
-- return  1 : 취소 성공
--         0 : 선점 내역 없음
--        -1 : 이미 롤백 처리된 요청

if not redis.call('SET', KEYS[3], '1', 'NX', 'EX', ARGV[2]) then
    return -1
end

if redis.call('SREM', KEYS[2], ARGV[1]) == 0 then
    return 0
end

if redis.call('EXISTS', KEYS[1]) == 1 then
    redis.call('INCR', KEYS[1])
end
return 1
