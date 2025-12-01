#!/bin/bash

# Redis 端口连接测试脚本
# 测试本地或远程 Redis 服务器是否在指定端口监听

REDIS_HOST="${1:-localhost}"
REDIS_PORT="${2:-6379}"

echo "=========================================="
echo "Redis 连接测试"
echo "=========================================="
echo "目标地址: $REDIS_HOST:$REDIS_PORT"
echo ""

# 方法1: 使用 lsof 检查端口是否被监听
echo "1. 检查端口是否被监听..."
if lsof -i :$REDIS_PORT > /dev/null 2>&1; then
    echo "   ✓ 端口 $REDIS_PORT 正在被监听"
    lsof -i :$REDIS_PORT | grep LISTEN
else
    echo "   ✗ 端口 $REDIS_PORT 未被监听"
fi
echo ""

# 方法2: 使用 nc (netcat) 测试 TCP 连接
echo "2. 测试 TCP 连接..."
if nc -zv -w 2 $REDIS_HOST $REDIS_PORT 2>&1 | grep -q "succeeded"; then
    echo "   ✓ TCP 连接成功"
else
    echo "   ✗ TCP 连接失败"
fi
echo ""

# 方法3: 发送 Redis PING 命令测试
echo "3. 发送 Redis PING 命令..."
RESPONSE=$(echo -e "PING\r\n" | nc -w 2 $REDIS_HOST $REDIS_PORT 2>&1)
if echo "$RESPONSE" | grep -q "PONG"; then
    echo "   ✓ Redis 服务器响应正常"
    echo "   响应: $RESPONSE"
else
    echo "   ✗ Redis 服务器无响应或响应异常"
    echo "   响应: $RESPONSE"
fi
echo ""

# 方法4: 使用 telnet 测试（如果可用）
echo "4. 使用 telnet 测试连接..."
if command -v telnet > /dev/null 2>&1; then
    timeout 2 telnet $REDIS_HOST $REDIS_PORT < /dev/null 2>&1 | head -3
else
    echo "   telnet 命令不可用，跳过此测试"
fi
echo ""

# 方法5: 检查进程信息
echo "5. 检查 Redis 进程..."
if ps aux | grep -E "redis-server.*:$REDIS_PORT" | grep -v grep > /dev/null 2>&1; then
    echo "   ✓ 找到 Redis 服务器进程"
    ps aux | grep -E "redis-server.*:$REDIS_PORT" | grep -v grep
else
    echo "   ⚠ 未找到 Redis 服务器进程（可能在其他机器上运行）"
fi
echo ""

echo "=========================================="
echo "测试完成"
echo "=========================================="

