-- 쿠폰 재고 선점 + 유저셋 추가 (원자적)
-- KEYS[1] = coupon:{eventId}:remaining-stock
-- KEYS[2] = coupon:{eventId}:users
-- ARGV[1] = userId
-- return  1 : 선점 성공
--        -1 : 이벤트 재고 키 없음 (COUPON_EVENT_NOT_FOUND)
--        -2 : 이미 선점/발급한 유저 (COUPON_ALREADY_ISSUED)
--        -3 : 재고 소진 (COUPON_SOLD_OUT)

local stock = redis.call('GET', KEYS[1])
if not stock then
    return -1
end

if redis.call('SISMEMBER', KEYS[2], ARGV[1]) == 1 then
    return -2
end

if tonumber(stock) <= 0 then
    return -3
end

redis.call('DECR', KEYS[1])
redis.call('SADD', KEYS[2], ARGV[1])
return 1
