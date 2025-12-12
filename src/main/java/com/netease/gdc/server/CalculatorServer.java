package com.netease.gdc.server;

import com.netease.gdc.proto.CalculatorProto.*;
import com.google.protobuf.BlockingService;
import com.google.protobuf.Descriptors;
import com.google.protobuf.Message;
import com.google.protobuf.RpcController;
import com.google.protobuf.RpcCallback;
import com.google.protobuf.ServiceException;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.logging.Logger;

/**
 * 原生Protobuf RPC服务器实现 - 使用BlockingService
 * 参考Hadoop的实现方式，使用protobuf的BlockingService接口
 */
public class CalculatorServer {
    private static final Logger logger = Logger.getLogger(CalculatorServer.class.getName());
    private ServerSocket serverSocket;
    private final int port;
    private volatile boolean running = false;
    private final BlockingService service;

    public CalculatorServer(int port) {
        this.port = port;
        // 创建BlockingService实现
        this.service = CalculatorService.newReflectiveBlockingService(new CalculatorServiceImpl());
    }

    public void start() throws IOException {
        serverSocket = new ServerSocket(port);
        running = true;
        logger.info("服务器启动，监听端口: " + port);

        // 添加关闭钩子
        Runtime.getRuntime().addShutdownHook(new Thread() {
            @Override
            public void run() {
                System.err.println("正在关闭服务器...");
                stop();
                System.err.println("服务器已关闭");
            }
        });

        // 主循环：接受客户端连接
        while (running) {
            try {
                Socket clientSocket = serverSocket.accept();
                logger.info("客户端连接: " + clientSocket.getRemoteSocketAddress());
                
                // 为每个客户端创建新线程处理
                new Thread(() -> handleClient(clientSocket)).start();
            } catch (IOException e) {
                if (running) {
                    logger.severe("接受连接时出错: " + e.getMessage());
                }
            }
        }
    }

    public void stop() {
        running = false;
        if (serverSocket != null && !serverSocket.isClosed()) {
            try {
                serverSocket.close();
            } catch (IOException e) {
                logger.severe("关闭服务器时出错: " + e.getMessage());
            }
        }
    }

    /**
     * 处理客户端请求
     */
    private void handleClient(Socket clientSocket) {
        try (DataInputStream in = new DataInputStream(clientSocket.getInputStream());
             DataOutputStream out = new DataOutputStream(clientSocket.getOutputStream())) {
            
            while (running && !clientSocket.isClosed()) {
                // 读取方法名
                String methodName = readString(in);
                if (methodName == null) {
                    break; // 连接关闭
                }

                logger.info("收到请求: method=" + methodName);

                // 处理RPC请求并发送响应
                processRpcRequest(in, out, methodName);
            }
        } catch (IOException e) {
            logger.warning("处理客户端请求时出错: " + e.getMessage());
        } finally {
            try {
                clientSocket.close();
            } catch (IOException e) {
                logger.warning("关闭客户端连接时出错: " + e.getMessage());
            }
        }
    }

    /**
     * 处理RPC请求
     */
    private void processRpcRequest(DataInputStream in, DataOutputStream out, String methodName) {
        try {
            // 获取方法描述符
            Descriptors.MethodDescriptor method = 
                CalculatorService.getDescriptor().findMethodByName(methodName);
            
            if (method == null) {
                sendError(out, "未知方法: " + methodName);
                return;
            }

            // 读取请求消息
            byte[] requestData = readBytes(in);
            if (requestData == null) {
                return; // 连接关闭
            }

            // 解析请求消息
            Message requestMessage = service.getRequestPrototype(method)
                    .getParserForType()
                    .parseFrom(requestData);

            // 创建RPC控制器
            RpcController controller = new SimpleRpcController();

            // 调用BlockingService
            Message responseMessage = service.callBlockingMethod(
                    method, controller, requestMessage);

            // 检查控制器错误
            if (controller.failed()) {
                sendError(out, controller.errorText());
                return;
            }

            // 发送成功响应
            sendResponse(out, responseMessage);

        } catch (Exception e) {
            logger.severe("处理请求时出错: " + e.getMessage());
            try {
                sendError(out, "服务器内部错误: " + e.getMessage());
            } catch (IOException ioException) {
                logger.severe("发送错误响应失败: " + ioException.getMessage());
            }
        }
    }

    /**
     * 从输入流读取字符串
     * 格式: [4字节长度][UTF-8字符串]
     */
    private String readString(DataInputStream in) throws IOException {
        try {
            int length = in.readInt();
            if (length < 0 || length > 1024) { // 限制方法名长度
                throw new IOException("无效的字符串长度: " + length);
            }
            if (length == 0) {
                return "";
            }
            byte[] data = new byte[length];
            in.readFully(data);
            return new String(data, "UTF-8");
        } catch (java.io.EOFException e) {
            return null; // 连接关闭
        }
    }

    /**
     * 从输入流读取字节数组
     * 格式: [4字节长度][数据]
     */
    private byte[] readBytes(DataInputStream in) throws IOException {
        try {
            int length = in.readInt();
            if (length < 0 || length > 10 * 1024 * 1024) { // 限制10MB
                throw new IOException("无效的数据长度: " + length);
            }
            if (length == 0) {
                return new byte[0];
            }
            byte[] data = new byte[length];
            in.readFully(data);
            return data;
        } catch (java.io.EOFException e) {
            return null; // 连接关闭
        }
    }

    /**
     * 发送响应消息
     * 格式: [4字节长度（正数）][protobuf序列化数据]
     */
    private void sendResponse(DataOutputStream out, Message response) throws IOException {
        byte[] data = response.toByteArray();
        out.writeInt(data.length);
        out.write(data);
        out.flush();
    }

    /**
     * 发送错误信息
     * 格式: [4字节长度（负数，表示错误）][UTF-8错误字符串]
     */
    private void sendError(DataOutputStream out, String error) throws IOException {
        byte[] errorBytes = error.getBytes("UTF-8");
        out.writeInt(-errorBytes.length); // 负数表示错误
        out.write(errorBytes);
        out.flush();
    }

    /**
     * 简单的RPC控制器实现
     */
    private static class SimpleRpcController implements RpcController {
        private String errorText;
        private boolean failed = false;

        @Override
        public void reset() {
            errorText = null;
            failed = false;
        }

        @Override
        public boolean failed() {
            return failed;
        }

        @Override
        public String errorText() {
            return errorText;
        }

        @Override
        public void startCancel() {
            // 不支持取消
        }

        @Override
        public void setFailed(String reason) {
            this.failed = true;
            this.errorText = reason;
        }

        @Override
        public boolean isCanceled() {
            return false;
        }

        @Override
        public void notifyOnCancel(RpcCallback<Object> callback) {
            // 不支持取消
        }
    }

    /**
     * CalculatorService实现类
     */
    private static class CalculatorServiceImpl implements CalculatorService.BlockingInterface {
        @Override
        public AddResponse add(RpcController controller, AddRequest request) 
                throws ServiceException {
            double result = request.getNum1() + request.getNum2();
            logger.info("加法: " + request.getNum1() + " + " + request.getNum2() + " = " + result);
            return AddResponse.newBuilder()
                    .setResult(result)
                    .build();
        }

        @Override
        public SubtractResponse subtract(RpcController controller, SubtractRequest request) 
                throws ServiceException {
            double result = request.getNum1() - request.getNum2();
            logger.info("减法: " + request.getNum1() + " - " + request.getNum2() + " = " + result);
            return SubtractResponse.newBuilder()
                    .setResult(result)
                    .build();
        }

        @Override
        public MultiplyResponse multiply(RpcController controller, MultiplyRequest request) 
                throws ServiceException {
            double result = request.getNum1() * request.getNum2();
            logger.info("乘法: " + request.getNum1() + " * " + request.getNum2() + " = " + result);
            return MultiplyResponse.newBuilder()
                    .setResult(result)
                    .build();
        }

        @Override
        public DivideResponse divide(RpcController controller, DivideRequest request) 
                throws ServiceException {
            if (request.getNum2() == 0) {
                controller.setFailed("除数不能为零");
                return DivideResponse.newBuilder()
                        .setError("除数不能为零")
                        .setResult(0)
                        .build();
            }
            double result = request.getNum1() / request.getNum2();
            logger.info("除法: " + request.getNum1() + " / " + request.getNum2() + " = " + result);
            return DivideResponse.newBuilder()
                    .setResult(result)
                    .build();
        }
    }

    public static void main(String[] args) throws IOException {
        CalculatorServer server = new CalculatorServer(50051);
        server.start();
    }
}
