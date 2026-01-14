# VPN流量捕获插件 - 使用说明

## 功能介绍

这是一个Android VPN流量捕获工具，可以作为插件被其他应用集成使用。支持：
- ✅ 按包名过滤流量
- ✅ 捕获HTTP请求和响应
- ✅ 识别HTTPS连接
- ✅ 完整的请求头、响应头和响应体
- ✅ 自动识别流量来源应用

## 作为插件集成

### 1. 在宿主应用中启动VPN服务（推荐方式）

```kotlin
// 启动VPN并捕获本应用的流量
val intent = Intent(context, VpnCaptureService::class.java).apply {
    action = VpnCaptureService.ACTION_CONNECT
    // 传入本应用的包名，只捕获本应用流量
    putExtra(VpnCaptureService.EXTRA_TARGET_PACKAGES, context.packageName)
}
context.startService(intent)
```

### 捕获其他指定应用的流量

```kotlin
// 也可以捕获其他指定包名的流量（可以多个，用逗号分隔）
val intent = Intent(context, VpnCaptureService::class.java).apply {
    action = VpnCaptureService.ACTION_CONNECT
    putExtra(VpnCaptureService.EXTRA_TARGET_PACKAGES, "com.tencent.mm,com.taobao.taobao")
}
context.startService(intent)
```

### 2. 停止VPN服务

```kotlin
val intent = Intent(context, VpnCaptureService::class.java).apply {
    action = VpnCaptureService.ACTION_DISCONNECT
}
context.startService(intent)
```

### 3. 捕获所有应用流量

如果不指定目标包名，则捕获所有应用的HTTP/HTTPS流量：

```kotlin
val intent = Intent(context, VpnCaptureService::class.java).apply {
    action = VpnCaptureService.ACTION_CONNECT
    // 不设置 EXTRA_TARGET_PACKAGES，捕获所有应用
}
context.startService(intent)
```

### 4. 动态更改目标包名

需要重启VPN服务才能生效：

```kotlin
// 先停止
val stopIntent = Intent(context, VpnCaptureService::class.java).apply {
    action = VpnCaptureService.ACTION_DISCONNECT
}
context.startService(stopIntent)

// 延迟后重新启动，设置新的包名
Handler(Looper.getMainLooper()).postDelayed({
    val startIntent = Intent(context, VpnCaptureService::class.java).apply {
        action = VpnCaptureService.ACTION_CONNECT
        putExtra(VpnCaptureService.EXTRA_TARGET_PACKAGES, "com.example.newapp")
    }
    context.startService(startIntent)
}, 500)
```

## 日志输出格式

所有捕获的流量都会通过Logcat输出，标签为 `VPN_CAPTURE`：

### HTTP请求日志
```
================================================================================
📤 HTTP请求
================================================================================
📦 应用包名: com.tencent.mm
--------------------------------------------------------------------------------
方法: GET
URL: http://api.example.com/user/info
源地址: 10.0.0.2:12345
目标地址: 192.168.1.100:80
--------------------------------------------------------------------------------
请求头:
  User-Agent: okhttp/4.9.0
  Authorization: Bearer xxx
  Content-Type: application/json
--------------------------------------------------------------------------------
请求体:
{"user_id": 123}
================================================================================
```

### HTTP响应日志
```
================================================================================
📥 HTTP响应
================================================================================
📦 应用包名: com.tencent.mm
--------------------------------------------------------------------------------
状态码: 200 OK
源地址: 192.168.1.100:80
目标地址: 10.0.0.2:12345
--------------------------------------------------------------------------------
响应头:
  Content-Type: application/json
  Content-Length: 256
--------------------------------------------------------------------------------
响应体:
{"code": 0, "data": {...}}
================================================================================
```

### HTTPS连接日志
```
================================================================================
🔒 HTTPS连接
================================================================================
协议: TLS/SSL
源地址: 10.0.0.2:54321
目标地址: 220.181.38.148:443
说明: HTTPS流量已加密，无法查看明文内容
================================================================================
```

## 权限要求

在 AndroidManifest.xml 中添加：

```xml
<uses-permission android:name="android.permission.INTERNET" />
<uses-permission android:name="android.permission.BIND_VPN_SERVICE" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_DATA_SYNC" />
```

## Intent常量

```kotlin
// Service Actions
VpnCaptureService.ACTION_CONNECT = "com.xyt.vpn_cap.START"
VpnCaptureService.ACTION_DISCONNECT = "com.xyt.vpn_cap.STOP"

// Intent Extras
VpnCaptureService.EXTRA_TARGET_PACKAGES = "target_packages"  // String，逗号分隔
```

## 注意事项

1. **VPN权限**：首次启动需要用户授权VPN权限
2. **包名过滤**：基于 `/proc/net/tcp` 识别连接所属应用，部分设备可能无权限访问
3. **HTTPS限制**：无法解密HTTPS流量内容，只能检测连接
4. **性能影响**：流量转发会增加一定延迟
5. **前台服务**：VPN运行时会显示通知栏图标

## 工作原理

1. 创建VPN隧道，接管系统网络流量
2. 解析IP、TCP、UDP数据包
3. 通过 `/proc/net/tcp` 查找连接对应的UID
4. 根据UID获取应用包名
5. 过滤目标包名的流量并解析HTTP协议
6. 转发数据包到真实服务器
7. 接收响应并回传给应用

## 调试

使用 adb logcat 查看日志：

```bash
# 只显示VPN捕获日志
adb logcat -s VPN_CAPTURE

# 保存日志到文件
adb logcat -s VPN_CAPTURE > vpn_capture.log
```

## 示例代码

完整的使用示例请参考 `MainActivity.kt` 中的实现。
