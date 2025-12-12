# Protobuf RPC 调用流程分析

## 一、整体架构

```
┌─────────────────┐                    ┌─────────────────┐
│   Calculator    │                    │   Calculator    │
│     Client      │                    │     Server      │
│                 │                    │                 │
│  ┌───────────┐ │                    │  ┌───────────┐ │
│  │BlockingRpc │ │                    │  │Blocking   │ │
│  │  Channel   │ │                    │  │ Service   │ │
│  └───────────┘ │                    │  └───────────┘ │
│        │        │                    │        │        │
│  ┌───────────┐ │                    │  ┌───────────┐ │
│  │Calculator │ │                    │  │Calculator │ │
│  │  Service  │ │                    │  │ServiceImpl │ │
│  │   Stub    │ │                    │  │            │ │
│  └───────────┘ │                    │  └───────────┘ │
└────────┬────────┘                    └────────┬────────┘
         │                                      │
         │         TCP Socket 连接              │
         └──────────────────────────────────────┘
```

## 二、时序图

### 2.1 完整RPC调用时序图

```mermaid
sequenceDiagram
    participant Client as 客户端<br/>CalculatorClient
    participant Stub as Service Stub<br/>(BlockingStub)
    participant Channel as BlockingRpcChannel<br/>(SocketRpcChannel)
    participant Socket as TCP Socket
    participant Server as 服务器<br/>CalculatorServer
    participant BlockingService as BlockingService
    participant Impl as CalculatorServiceImpl

    Note over Client,Impl: 1. 连接建立阶段
    Client->>Socket: connect(host, port)
    Socket->>Server: 接受连接
    Server->>Server: 创建新线程处理
    
    Note over Client,Impl: 2. RPC调用阶段（以add方法为例）
    Client->>Client: add(10, 5)
    Client->>Stub: service.add(controller, request)
    Stub->>Channel: callBlockingMethod(method, controller, request, responsePrototype)
    
    Note over Channel: 3. 发送请求
    Channel->>Channel: writeString(out, "add")
    Channel->>Socket: 写入方法名长度(3) + "add"
    Channel->>Channel: writeBytes(out, request.toByteArray())
    Channel->>Socket: 写入请求长度 + AddRequest序列化数据
    
    Note over Server: 4. 服务器接收和处理
    Socket->>Server: 读取方法名
    Server->>Server: readString(in) -> "add"
    Socket->>Server: 读取请求数据
    Server->>Server: readBytes(in) -> AddRequest字节数组
    Server->>Server: 根据方法名查找MethodDescriptor
    Server->>Server: 解析AddRequest消息
    Server->>BlockingService: callBlockingMethod(method, controller, requestMessage)
    BlockingService->>Impl: add(controller, request)
    Impl->>Impl: 计算: 10 + 5 = 15
    Impl->>BlockingService: 返回AddResponse(result=15)
    BlockingService->>Server: 返回AddResponse消息
    
    Note over Server: 5. 发送响应
    Server->>Server: sendResponse(out, responseMessage)
    Server->>Socket: 写入响应长度(正数) + AddResponse序列化数据
    
    Note over Channel: 6. 客户端接收响应
    Socket->>Channel: 读取响应长度
    Channel->>Channel: 判断长度 > 0 (成功)
    Socket->>Channel: 读取响应数据
    Channel->>Channel: 解析AddResponse消息
    Channel->>Stub: 返回AddResponse对象
    Stub->>Client: 返回AddResponse
    Client->>Client: 提取result = 15
    Client->>Client: 返回15.0
```

### 2.2 错误处理时序图

```mermaid
sequenceDiagram
    participant Client as 客户端
    participant Channel as BlockingRpcChannel
    participant Socket as TCP Socket
    participant Server as 服务器
    participant BlockingService as BlockingService
    participant Impl as CalculatorServiceImpl

    Client->>Channel: callBlockingMethod("divide", ...)
    Channel->>Socket: 发送方法名 "divide"
    Channel->>Socket: 发送DivideRequest(num1=10, num2=0)
    
    Socket->>Server: 接收方法名和请求
    Server->>BlockingService: callBlockingMethod(...)
    BlockingService->>Impl: divide(controller, request)
    Impl->>Impl: 检测到 num2 == 0
    Impl->>Impl: controller.setFailed("除数不能为零")
    Impl->>BlockingService: 返回DivideResponse(error="除数不能为零")
    BlockingService->>Server: 返回响应，controller.failed() = true
    Server->>Server: 检测到controller.failed()
    Server->>Socket: 发送错误响应: 长度(-errorBytes.length) + 错误字符串
    
    Socket->>Channel: 读取响应长度(负数)
    Channel->>Channel: 检测到负数，表示错误
    Channel->>Channel: 读取错误字符串
    Channel->>Channel: controller.setFailed(error)
    Channel->>Client: 抛出ServiceException
    Client->>Client: 捕获异常并处理
```

## 三、数据流图

### 3.1 请求数据流

```
客户端请求流程:
┌─────────────────────────────────────────────────────────┐
│ 1. 业务层调用                                            │
│    client.add(10, 5)                                    │
└──────────────────┬──────────────────────────────────────┘
                   │
                   ▼
┌─────────────────────────────────────────────────────────┐
│ 2. Service Stub层                                       │
│    service.add(controller, AddRequest)                  │
│    - 创建AddRequest消息对象                              │
│    - 调用BlockingRpcChannel                             │
└──────────────────┬──────────────────────────────────────┘
                   │
                   ▼
┌─────────────────────────────────────────────────────────┐
│ 3. BlockingRpcChannel层                                 │
│    callBlockingMethod(method, controller, request, ...) │
│    - 获取方法名: "add"                                   │
│    - 序列化请求: request.toByteArray()                  │
└──────────────────┬──────────────────────────────────────┘
                   │
                   ▼
┌─────────────────────────────────────────────────────────┐
│ 4. 网络传输层                                           │
│    协议格式:                                             │
│    [4字节: 方法名长度=3]                                 │
│    [3字节: "add"]                                       │
│    [4字节: 请求数据长度]                                 │
│    [N字节: AddRequest序列化数据]                         │
└──────────────────┬──────────────────────────────────────┘
                   │
                   ▼ TCP Socket传输
```

### 3.2 响应数据流

```
服务器响应流程:
┌─────────────────────────────────────────────────────────┐
│ 1. 网络接收层                                           │
│    读取方法名长度 → "add"                                │
│    读取请求数据长度 → AddRequest字节数组                 │
└──────────────────┬──────────────────────────────────────┘
                   │
                   ▼
┌─────────────────────────────────────────────────────────┐
│ 2. 路由和解析层                                          │
│    - 根据方法名查找MethodDescriptor                      │
│    - 解析AddRequest消息                                   │
└──────────────────┬──────────────────────────────────────┘
                   │
                   ▼
┌─────────────────────────────────────────────────────────┐
│ 3. BlockingService层                                    │
│    callBlockingMethod(method, controller, request)       │
│    - 路由到CalculatorServiceImpl.add()                   │
└──────────────────┬──────────────────────────────────────┘
                   │
                   ▼
┌─────────────────────────────────────────────────────────┐
│ 4. 业务实现层                                            │
│    CalculatorServiceImpl.add()                           │
│    - 执行计算: 10 + 5 = 15                               │
│    - 构建AddResponse(result=15)                          │
└──────────────────┬──────────────────────────────────────┘
                   │
                   ▼
┌─────────────────────────────────────────────────────────┐
│ 5. 响应发送层                                           │
│    协议格式:                                             │
│    [4字节: 响应长度(正数)]                               │
│    [N字节: AddResponse序列化数据]                         │
└──────────────────┬──────────────────────────────────────┘
                   │
                   ▼ TCP Socket传输
```

## 四、关键组件说明

### 4.1 客户端组件

| 组件 | 职责 | 关键方法 |
|------|------|----------|
| `CalculatorClient` | 客户端入口，提供业务方法 | `add()`, `subtract()`, `multiply()`, `divide()` |
| `CalculatorService.BlockingStub` | Service代理，封装RPC调用 | `add()`, `subtract()`, `multiply()`, `divide()` |
| `SocketRpcChannel` | 实现BlockingRpcChannel，处理网络传输 | `callBlockingMethod()` |
| `SimpleRpcController` | RPC控制器，处理错误和取消 | `setFailed()`, `failed()`, `errorText()` |

### 4.2 服务端组件

| 组件 | 职责 | 关键方法 |
|------|------|----------|
| `CalculatorServer` | 服务器主类，监听连接 | `start()`, `handleClient()` |
| `BlockingService` | RPC服务，路由请求到具体实现 | `callBlockingMethod()` |
| `CalculatorServiceImpl` | 业务逻辑实现 | `add()`, `subtract()`, `multiply()`, `divide()` |
| `SimpleRpcController` | RPC控制器，处理错误 | `setFailed()`, `failed()` |

## 五、协议格式详解

### 5.1 请求协议格式

```
┌─────────────────────────────────────────────────────────┐
│ 请求消息格式                                             │
├─────────────────────────────────────────────────────────┤
│ 字段1: 方法名                                            │
│   - 长度: 4字节 (int)                                    │
│   - 内容: UTF-8编码的字符串，如 "add"                    │
│                                                          │
│ 字段2: 请求消息                                          │
│   - 长度: 4字节 (int)                                    │
│   - 内容: Protobuf序列化的请求消息                        │
│     (如AddRequest的序列化字节数组)                        │
└─────────────────────────────────────────────────────────┘

示例: add(10, 5)
[00 00 00 03] [61 64 64] [00 00 00 0C] [0A ...]
 长度=3      "add"      长度=12      AddRequest数据
```

### 5.2 响应协议格式

```
┌─────────────────────────────────────────────────────────┐
│ 成功响应格式                                             │
├─────────────────────────────────────────────────────────┤
│ 字段: 响应消息                                           │
│   - 长度: 4字节 (int, 正数)                              │
│   - 内容: Protobuf序列化的响应消息                        │
│     (如AddResponse的序列化字节数组)                      │
└─────────────────────────────────────────────────────────┘

┌─────────────────────────────────────────────────────────┐
│ 错误响应格式                                             │
├─────────────────────────────────────────────────────────┤
│ 字段: 错误信息                                           │
│   - 长度: 4字节 (int, 负数，如-10表示错误字符串长度10)   │
│   - 内容: UTF-8编码的错误字符串                          │
└─────────────────────────────────────────────────────────┘

示例: 成功响应
[00 00 00 09] [0A ...]
 长度=9      AddResponse数据

示例: 错误响应
[FF FF FF F6] [E9 99 A4 E6 95 B0 E4 B8 8D E8 83 BD E4 B8 BA E9 9B B6]
 长度=-10     "除数不能为零" (UTF-8)
```

## 六、调用流程步骤详解

### 6.1 客户端调用步骤

1. **业务调用**
   ```java
   double result = client.add(10, 5);
   ```

2. **Service Stub调用**
   ```java
   AddRequest request = AddRequest.newBuilder()
       .setNum1(10).setNum2(5).build();
   AddResponse response = service.add(controller, request);
   ```

3. **BlockingRpcChannel调用**
   ```java
   // 发送方法名
   writeString(out, "add");
   // 发送请求
   writeBytes(out, request.toByteArray());
   // 接收响应
   int length = in.readInt();
   if (length < 0) {
       // 处理错误
   } else {
       // 读取响应数据并解析
   }
   ```

### 6.2 服务端处理步骤

1. **接收连接**
   ```java
   Socket clientSocket = serverSocket.accept();
   new Thread(() -> handleClient(clientSocket)).start();
   ```

2. **读取请求**
   ```java
   String methodName = readString(in);  // "add"
   byte[] requestData = readBytes(in);   // AddRequest序列化数据
   ```

3. **路由和处理**
   ```java
   MethodDescriptor method = 
       CalculatorService.getDescriptor().findMethodByName(methodName);
   Message requestMessage = service.getRequestPrototype(method)
       .getParserForType().parseFrom(requestData);
   Message responseMessage = service.callBlockingMethod(
       method, controller, requestMessage);
   ```

4. **发送响应**
   ```java
   sendResponse(out, responseMessage);
   // 或发送错误
   sendError(out, errorMessage);
   ```

## 七、线程模型

```
服务器端线程模型:
┌─────────────────────────────────────────────────────────┐
│ 主线程 (Main Thread)                                     │
│  - 监听端口                                              │
│  - 接受连接                                              │
│  - 为每个连接创建新线程                                  │
└──────────────────┬──────────────────────────────────────┘
                   │
        ┌──────────┴──────────┐
        │                     │
        ▼                     ▼
┌──────────────┐    ┌──────────────┐
│ 客户端线程1   │    │ 客户端线程2   │
│ handleClient()│    │ handleClient()│
│              │    │              │
│ - 读取请求    │    │ - 读取请求    │
│ - 处理请求    │    │ - 处理请求    │
│ - 发送响应    │    │ - 发送响应    │
└──────────────┘    └──────────────┘
```

## 八、错误处理机制

### 8.1 错误类型

1. **业务错误**（如除零）
   - 通过 `RpcController.setFailed()` 设置
   - 服务器返回错误响应（负数长度 + 错误字符串）

2. **网络错误**（如连接断开）
   - 抛出 `IOException`
   - 客户端捕获并转换为 `ServiceException`

3. **协议错误**（如未知方法）
   - 服务器检测到未知方法名
   - 返回错误响应

### 8.2 错误传播路径

```
业务层错误
    ↓
RpcController.setFailed()
    ↓
服务器检测 controller.failed()
    ↓
sendError(out, errorMessage)
    ↓
网络传输（负数长度 + 错误字符串）
    ↓
客户端检测到负数长度
    ↓
controller.setFailed(error)
    ↓
抛出ServiceException
    ↓
客户端捕获并处理
```

## 九、性能特点

1. **同步阻塞**: 客户端调用会阻塞直到收到响应
2. **多线程**: 服务器为每个客户端连接创建独立线程
3. **序列化**: 使用protobuf进行高效序列化
4. **简单协议**: 最小化协议开销，直接传输protobuf数据

## 十、总结

整个RPC调用流程遵循标准的请求-响应模式：

1. **客户端**: 业务调用 → Service Stub → BlockingRpcChannel → 网络传输
2. **网络**: TCP Socket传输，使用简单的长度前缀协议
3. **服务端**: 网络接收 → 路由解析 → BlockingService → 业务实现 → 响应返回
4. **错误处理**: 通过RpcController和协议中的错误标志进行统一处理

这种设计参考了Hadoop的实现方式，使用protobuf原生的BlockingService和BlockingRpcChannel接口，避免了gRPC的复杂性，同时保持了良好的可扩展性和类型安全。

