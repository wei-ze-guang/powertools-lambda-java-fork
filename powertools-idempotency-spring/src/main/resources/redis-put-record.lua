-- Redis Lua script for atomic putRecord operation
-- This script ensures atomicity when checking and setting idempotency records
--
-- KEYS[1]: The Redis key
-- ARGV[1]: The serialized DataRecord JSON
-- ARGV[2]: TTL in seconds (as string)
-- ARGV[3]: Current timestamp in seconds (as string) for expiration check
--
-- Returns:
--   "OK" if key was set successfully (new key or expired key was overwritten)
--   "EXISTS:<existing_data>" if key exists and is not expired (existing_data is the JSON)

local key = KEYS[1]
local newValue = ARGV[1]
local ttl = tonumber(ARGV[2])
local currentTimestamp = tonumber(ARGV[3])

-- Try to set the key only if it doesn't exist (SET NX)
local setResult = redis.call('SET', key, newValue, 'NX')
if setResult then
    -- Key was set successfully, set TTL if provided
    if ttl and ttl > 0 then
        redis.call('EXPIRE', key, ttl)
    end
    return "OK"
else
    -- Key already exists, get the existing value
    local existingValue = redis.call('GET', key)
    if existingValue then
        -- Parse the JSON to check expiry timestamp
        -- We'll use a simple string match to extract expiryTimestamp from JSON
        -- Format: "expiryTimestamp":1234567890 or "expiryTimestamp": 1234567890
        local expiryMatch = string.match(existingValue, '"expiryTimestamp"%s*:%s*(%d+)')
        if expiryMatch then
            local expiryTimestamp = tonumber(expiryMatch)
            if expiryTimestamp and expiryTimestamp > currentTimestamp then
                -- Record exists and is not expired
                return "EXISTS:" .. existingValue
            else
                -- Record exists but is expired, overwrite it atomically
                redis.call('SET', key, newValue)
                if ttl and ttl > 0 then
                    redis.call('EXPIRE', key, ttl)
                end
                return "OK"
            end
        else
            -- Cannot parse expiry timestamp from JSON, treat as expired and overwrite
            -- This handles corrupted or malformed data
            redis.call('SET', key, newValue)
            if ttl and ttl > 0 then
                redis.call('EXPIRE', key, ttl)
            end
            return "OK"
        end
    else
        -- Key exists but value is null (shouldn't happen in normal operation), set it
        redis.call('SET', key, newValue)
        if ttl and ttl > 0 then
            redis.call('EXPIRE', key, ttl)
        end
        return "OK"
    end
end

