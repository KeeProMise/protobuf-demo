# Protobuf RPC 调用流程图

本文档包含各种可视化图表，展示RPC调用的完整流程。

## 一、系统架构图

```mermaid
graph TB
    subgraph Client["客户端 (CalculatorClient)"]
        A[业务层<br/>add/subtract/multiply/divide]
        B[Service Stub<br/>CalculatorService.BlockingStub]
        C[BlockingRpcChannel<br/>SocketRpcChannel]
        D[Socket连接]
        A --> B
        B --> C
        C --> D
    end
    
    subgraph Network["网络传输层"]
        E[TCP Socket]
        D --> E
    end
    
    subgraph Server["服务端 (CalculatorServer)"]
        F[Socket接收]
        G[请求解析<br/>readString/readBytes]
        H[BlockingService<br/>路由处理]
        I[业务实现<br/>CalculatorServiceImpl]
        E --> F
        F --> G
        G --> H
        H --> I
        I --> H
        H --> J[响应发送<br/>sendResponse/sendError]
        J --> F
    end
    
    F --> E
    E --> D
    D --> C
    C --> B
    B --> A
```

## 二、完整调用时序图

```mermaid
sequenceDiagram
    autonumber
    participant User as 用户代码
    participant Client as CalculatorClient
    participant Stub as Service Stub
    participant Channel as SocketRpcChannel
    participant Socket as TCP Socket
    participant Server as CalculatorServer
    participant Service as BlockingService
    participant Impl as CalculatorServiceImpl

    Note over User,Impl: === 连接建立阶段 ===
    User->>Client: new CalculatorClient(host, port)
    User->>Client: connect()
    Client->>Socket: new Socket(host, port)
    Socket->>Server: TCP连接建立
    Server->>Server: accept() 接受连接
    Server->>Server: 创建新线程 handleClient()
    Server-->>Client: 连接成功

    Note over User,Impl: === RPC调用阶段 (以add为例) ===
    User->>Client: add(10, 5)
    
    Note over Client: 1. 构建请求消息
    Client->>Client: AddRequest.newBuilder()<br/>.setNum1(10)<br/>.setNum2(5)<br/>.build()
    
    Note over Client: 2. 调用Service Stub
    Client->>Stub: service.add(controller, request)
    
    Note over Stub: 3. 调用BlockingRpcChannel
    Stub->>Channel: callBlockingMethod(method,<br/>controller, request,<br/>responsePrototype)
    
    Note over Channel: 4. 发送方法名
    Channel->>Channel: writeString(out, "add")
    Channel->>Socket: 写入: [长度=3][UTF-8:"add"]
    
    Note over Channel: 5. 发送请求数据
    Channel->>Channel: request.toByteArray()
    Channel->>Socket: 写入: [长度][AddRequest序列化数据]
    
    Note over Server: 6. 服务器接收方法名
    Socket->>Server: 读取方法名长度
    Socket->>Server: 读取方法名字符串
    Server->>Server: readString(in) → "add"
    
    Note over Server: 7. 服务器接收请求数据
    Socket->>Server: 读取请求数据长度
    Socket->>Server: 读取请求数据字节
    Server->>Server: readBytes(in) → byte[]
    
    Note over Server: 8. 路由到处理方法
    Server->>Server: findMethodByName("add")
    Server->>Server: 解析AddRequest消息
    
    Note over Server: 9. 调用BlockingService
    Server->>Service: callBlockingMethod(method,<br/>controller, requestMessage)
    
    Note over Service: 10. 路由到业务实现
    Service->>Impl: add(controller, request)
    
    Note over Impl: 11. 执行业务逻辑
    Impl->>Impl: 计算: 10 + 5 = 15
    Impl->>Impl: 构建AddResponse(result=15)
    Impl-->>Service: 返回AddResponse
    
    Service-->>Server: 返回AddResponse消息
    
    Note over Server: 12. 检查错误
    Server->>Server: controller.failed()?
    alt 无错误
        Note over Server: 13. 发送成功响应
        Server->>Server: sendResponse(out, responseMessage)
        Server->>Socket: 写入: [正数长度][AddResponse序列化数据]
    else 有错误
        Note over Server: 发送错误响应
        Server->>Server: sendError(out, errorMessage)
        Server->>Socket: 写入: [负数长度][错误字符串]
    end
    
    Note over Channel: 14. 客户端接收响应
    Socket->>Channel: 读取响应长度
    Channel->>Channel: 判断长度符号
    
    alt 成功响应 (长度 > 0)
        Socket->>Channel: 读取响应数据
        Channel->>Channel: 解析AddResponse消息
        Channel-->>Stub: 返回AddResponse对象
        Stub-->>Client: 返回AddResponse
        Client->>Client: response.getResult() → 15.0
        Client-->>User: 返回15.0
    else 错误响应 (长度 < 0)
        Socket->>Channel: 读取错误字符串
        Channel->>Channel: controller.setFailed(error)
        Channel-->>Stub: 抛出ServiceException
        Stub-->>Client: 抛出ServiceException
        Client-->>User: 抛出异常
    end
```

## 三、数据流图

```mermaid
flowchart TD
    Start([客户端调用<br/>client.add10, 5]) --> BuildReq[构建AddRequest消息<br/>num1=10, num2=5]
    BuildReq --> Serialize[序列化请求<br/>request.toByteArray]
    Serialize --> SendMethod[发送方法名<br/>writeString: 'add']
    SendMethod --> SendReq[发送请求数据<br/>writeBytes: AddRequest字节]
    
    SendReq --> Network[TCP Socket传输]
    
    Network --> RecvMethod[服务器接收方法名<br/>readString: 'add']
    RecvMethod --> RecvReq[服务器接收请求数据<br/>readBytes: AddRequest字节]
    RecvReq --> Parse[解析AddRequest消息<br/>parseFrom]
    Parse --> Route[路由到方法<br/>findMethodByName]
    
    Route --> CallService[调用BlockingService<br/>callBlockingMethod]
    CallService --> CallImpl[调用业务实现<br/>CalculatorServiceImpl.add]
    CallImpl --> Calculate[执行计算<br/>10 + 5 = 15]
    Calculate --> BuildResp[构建AddResponse<br/>result=15]
    
    BuildResp --> SerializeResp[序列化响应<br/>response.toByteArray]
    SerializeResp --> SendResp[发送响应<br/>sendResponse]
    SendResp --> Network2[TCP Socket传输]
    
    Network2 --> RecvResp[客户端接收响应<br/>readInt + readBytes]
    RecvResp --> ParseResp[解析AddResponse消息<br/>parseFrom]
    ParseResp --> Extract[提取结果<br/>response.getResult]
    Extract --> End([返回结果: 15.0])
```

## 四、错误处理流程图

```mermaid
flowchart TD
    Start([RPC调用]) --> CheckMethod{方法存在?}
    CheckMethod -->|否| Error1[返回错误: 未知方法]
    CheckMethod -->|是| ParseReq[解析请求消息]
    
    ParseReq --> CallService[调用BlockingService]
    CallService --> Business[执行业务逻辑]
    
    Business --> CheckError{业务错误?}
    CheckError -->|是| SetFailed[controller.setFailed]
    CheckError -->|否| BuildResp[构建响应消息]
    
    SetFailed --> CheckController{controller.failed?}
    CheckController -->|是| SendError[发送错误响应<br/>负数长度+错误字符串]
    CheckController -->|否| BuildResp
    
    BuildResp --> SendResp[发送成功响应<br/>正数长度+响应数据]
    
    SendError --> ClientRecv[客户端接收]
    SendResp --> ClientRecv
    
    ClientRecv --> CheckLength{响应长度符号?}
    CheckLength -->|< 0 错误| ReadError[读取错误字符串]
    CheckLength -->|> 0 成功| ReadResp[读取响应数据]
    
    ReadError --> SetFailedClient[controller.setFailed]
    SetFailedClient --> ThrowException[抛出ServiceException]
    ThrowException --> HandleError[客户端处理异常]
    
    ReadResp --> ParseResp[解析响应消息]
    ParseResp --> ReturnResult[返回结果]
    
    Error1 --> SendError
```

## 五、协议格式图

```mermaid
graph LR
    subgraph Request["请求协议格式"]
        R1["[4字节: 方法名长度]"]
        R2["[N字节: UTF-8方法名<br/>如: 'add'"]
        R3["[4字节: 请求数据长度]"]
        R4["[N字节: Protobuf序列化数据<br/>如: AddRequest"]
        R1 --> R2
        R2 --> R3
        R3 --> R4
    end
    
    subgraph ResponseSuccess["成功响应格式"]
        S1["[4字节: 响应长度 > 0]"]
        S2["[N字节: Protobuf序列化数据<br/>如: AddResponse"]
        S1 --> S2
    end
    
    subgraph ResponseError["错误响应格式"]
        E1["[4字节: 错误长度 < 0<br/>如: -10"]
        E2["[N字节: UTF-8错误字符串<br/>如: '除数不能为零'"]
        E1 --> E2
    end
```

## 六、线程模型图

```mermaid
graph TB
    subgraph MainThread["主线程 (Main Thread)"]
        A[启动服务器<br/>CalculatorServer.start]
        B[监听端口<br/>ServerSocket.accept]
        C[接受连接]
    end
    
    subgraph ClientThread1["客户端线程 1"]
        D1[handleClient socket1]
        E1[读取请求]
        F1[处理请求]
        G1[发送响应]
        D1 --> E1
        E1 --> F1
        F1 --> G1
    end
    
    subgraph ClientThread2["客户端线程 2"]
        D2[handleClient socket2]
        E2[读取请求]
        F2[处理请求]
        G2[发送响应]
        D2 --> E2
        E2 --> F2
        F2 --> G2
    end
    
    subgraph ClientThreadN["客户端线程 N"]
        DN[handleClient socketN]
        EN[读取请求]
        FN[处理请求]
        GN[发送响应]
        DN --> EN
        EN --> FN
        FN --> GN
    end
    
    A --> B
    B --> C
    C -->|创建线程| D1
    C -->|创建线程| D2
    C -->|创建线程| DN
```

## 七、组件交互图

```mermaid
graph TB
    subgraph ClientComponents["客户端组件"]
        CC[CalculatorClient<br/>业务接口]
        CS[CalculatorService<br/>.BlockingStub<br/>Service代理]
        CR[SocketRpcChannel<br/>BlockingRpcChannel实现]
        SC[SimpleRpcController<br/>RPC控制器]
    end
    
    subgraph ServerComponents["服务端组件"]
        SS[CalculatorServer<br/>服务器主类]
        BS[BlockingService<br/>RPC服务]
        SI[CalculatorServiceImpl<br/>业务实现]
        SR[SimpleRpcController<br/>RPC控制器]
    end
    
    CC -->|调用| CS
    CS -->|使用| CR
    CS -->|使用| SC
    CR -->|网络传输| SS
    
    SS -->|调用| BS
    BS -->|路由到| SI
    BS -->|使用| SR
    SI -->|返回| BS
    BS -->|返回| SS
    SS -->|网络传输| CR
```

## 八、状态转换图

```mermaid
stateDiagram-v2
    [*] --> 客户端初始化
    客户端初始化 --> 连接建立: connect()
    连接建立 --> 等待调用: 连接成功
    
    等待调用 --> 构建请求: 调用add/subtract等
    构建请求 --> 序列化请求: 创建Request消息
    序列化请求 --> 发送请求: toByteArray()
    发送请求 --> 等待响应: 网络传输
    
    等待响应 --> 接收响应: 服务器处理完成
    接收响应 --> 解析响应: 读取数据
    解析响应 --> 检查错误: parseFrom()
    
    检查错误 --> 返回结果: 成功
    检查错误 --> 抛出异常: 失败
    
    返回结果 --> 等待调用: 完成
    抛出异常 --> 等待调用: 处理异常
    
    等待调用 --> [*]: shutdown()
    
    state 服务器端 {
        [*] --> 监听端口
        监听端口 --> 接受连接: accept()
        接受连接 --> 读取请求: 新线程
        读取请求 --> 解析请求: readString/readBytes
        解析请求 --> 路由方法: findMethodByName
        路由方法 --> 调用服务: callBlockingMethod
        调用服务 --> 执行业务: CalculatorServiceImpl
        执行业务 --> 构建响应: 计算结果
        构建响应 --> 发送响应: sendResponse/sendError
        发送响应 --> 读取请求: 继续处理
        读取请求 --> [*]: 连接关闭
    }
```

## 九、调用栈图

```
客户端调用栈:
┌─────────────────────────────────────────┐
│ CalculatorClient.add(10, 5)            │  ← 业务层
├─────────────────────────────────────────┤
│ CalculatorService.BlockingStub.add()   │  ← Service代理层
├─────────────────────────────────────────┤
│ SocketRpcChannel.callBlockingMethod()  │  ← Channel层
├─────────────────────────────────────────┤
│ writeString(out, "add")                 │  ← 网络传输层
│ writeBytes(out, requestData)           │
│ readInt() / readBytes()                 │
└─────────────────────────────────────────┘

服务端调用栈:
┌─────────────────────────────────────────┐
│ CalculatorServer.handleClient()         │  ← 连接处理层
├─────────────────────────────────────────┤
│ readString(in) / readBytes(in)          │  ← 网络接收层
├─────────────────────────────────────────┤
│ processRpcRequest()                      │  ← 请求处理层
├─────────────────────────────────────────┤
│ BlockingService.callBlockingMethod()    │  ← Service层
├─────────────────────────────────────────┤
│ CalculatorServiceImpl.add()              │  ← 业务实现层
└─────────────────────────────────────────┘
```

## 十、消息格式详细说明

### 10.1 请求消息示例

```
调用: client.add(10, 5)

网络传输字节流:
┌─────────────────────────────────────────────────────────┐
│ 偏移  │ 字节值        │ 说明                              │
├───────┼──────────────┼───────────────────────────────────┤
│ 0-3   │ 00 00 00 03  │ 方法名长度 = 3                     │
│ 4-6   │ 61 64 64     │ UTF-8编码的 "add"                  │
│ 7-10  │ 00 00 00 0C  │ 请求数据长度 = 12                  │
│ 11-22 │ 0A 04 ...    │ AddRequest序列化数据                │
│       │              │ (num1=10, num2=5)                  │
└─────────────────────────────────────────────────────────┘
```

### 10.2 成功响应示例

```
响应: AddResponse(result=15)

网络传输字节流:
┌─────────────────────────────────────────────────────────┐
│ 偏移  │ 字节值        │ 说明                              │
├───────┼──────────────┼───────────────────────────────────┤
│ 0-3   │ 00 00 00 09  │ 响应长度 = 9 (正数，表示成功)      │
│ 4-12  │ 0A 04 ...    │ AddResponse序列化数据              │
│       │              │ (result=15)                        │
└─────────────────────────────────────────────────────────┘
```

### 10.3 错误响应示例

```
错误: "除数不能为零"

网络传输字节流:
┌─────────────────────────────────────────────────────────┐
│ 偏移  │ 字节值        │ 说明                              │
├───────┼──────────────┼───────────────────────────────────┤
│ 0-3   │ FF FF FF F6  │ 错误长度 = -10 (负数，表示错误)    │
│ 4-13  │ E9 99 A4 ... │ UTF-8编码的错误字符串              │
│       │              │ "除数不能为零"                      │
└─────────────────────────────────────────────────────────┘
```

## 十一、性能分析

```mermaid
graph LR
    A[客户端调用] -->|~1ms| B[序列化请求]
    B -->|~0.5ms| C[网络发送]
    C -->|~2-10ms| D[网络传输]
    D -->|~0.5ms| E[服务器接收]
    E -->|~1ms| F[解析请求]
    F -->|~0.1ms| G[路由方法]
    G -->|~0.1ms| H[业务处理]
    H -->|~1ms| I[序列化响应]
    I -->|~0.5ms| J[网络发送]
    J -->|~2-10ms| K[网络传输]
    K -->|~0.5ms| L[客户端接收]
    L -->|~1ms| M[解析响应]
    
    style H fill:#90EE90
    style D fill:#FFB6C1
    style K fill:#FFB6C1
```

**性能特点:**
- 序列化/反序列化: ~1-2ms (protobuf高效)
- 网络传输: ~2-10ms (取决于网络延迟)
- 业务处理: ~0.1ms (简单计算)
- 总延迟: ~8-25ms (本地网络环境)

