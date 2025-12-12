package com.netease.gdc.client;

import com.netease.gdc.proto.CalculatorProto.*;
import com.google.protobuf.BlockingRpcChannel;
import com.google.protobuf.Descriptors;
import com.google.protobuf.Message;
import com.google.protobuf.RpcController;
import com.google.protobuf.RpcCallback;
import com.google.protobuf.ServiceException;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.util.logging.Logger;

/**
 * 原生Protobuf RPC客户端实现 - 使用BlockingRpcChannel
 * 参考Hadoop的实现方式，使用protobuf的BlockingRpcChannel接口
 */
public class CalculatorClient {
    private static final Logger logger = Logger.getLogger(CalculatorClient.class.getName());
    private final String host;
    private final int port;
    private Socket socket;
    private DataInputStream in;
    private DataOutputStream out;
    private BlockingRpcChannel channel;
    private CalculatorService.BlockingInterface service;

    public CalculatorClient(String host, int port) {
        this.host = host;
        this.port = port;
    }

    /**
     * 连接到服务器
     */
    public void connect() throws IOException {
        socket = new Socket(host, port);
        in = new DataInputStream(socket.getInputStream());
        out = new DataOutputStream(socket.getOutputStream());
        logger.info("已连接到服务器: " + host + ":" + port);
        
        // 创建BlockingRpcChannel
        channel = new SocketRpcChannel();
        
        // 创建Service代理
        service = CalculatorService.newBlockingStub(channel);
    }

    /**
     * 关闭连接
     */
    public void shutdown() throws IOException {
        if (socket != null && !socket.isClosed()) {
            socket.close();
        }
    }

    /**
     * 加法 - 同步阻塞调用
     */
    public double add(double num1, double num2) throws IOException {
        try {
            AddRequest request = AddRequest.newBuilder()
                    .setNum1(num1)
                    .setNum2(num2)
                    .build();
            
            RpcController controller = new SimpleRpcController();
            AddResponse response = service.add(controller, request);
            
            if (controller.failed()) {
                throw new RuntimeException("计算错误: " + controller.errorText());
            }
            
            return response.getResult();
        } catch (ServiceException e) {
            throw new IOException("RPC调用失败: " + e.getMessage(), e);
        }
    }

    /**
     * 减法 - 同步阻塞调用
     */
    public double subtract(double num1, double num2) throws IOException {
        try {
            SubtractRequest request = SubtractRequest.newBuilder()
                    .setNum1(num1)
                    .setNum2(num2)
                    .build();
            
            RpcController controller = new SimpleRpcController();
            SubtractResponse response = service.subtract(controller, request);
            
            if (controller.failed()) {
                throw new RuntimeException("计算错误: " + controller.errorText());
            }
            
            return response.getResult();
        } catch (ServiceException e) {
            throw new IOException("RPC调用失败: " + e.getMessage(), e);
        }
    }

    /**
     * 乘法 - 同步阻塞调用
     */
    public double multiply(double num1, double num2) throws IOException {
        try {
            MultiplyRequest request = MultiplyRequest.newBuilder()
                    .setNum1(num1)
                    .setNum2(num2)
                    .build();
            
            RpcController controller = new SimpleRpcController();
            MultiplyResponse response = service.multiply(controller, request);
            
            if (controller.failed()) {
                throw new RuntimeException("计算错误: " + controller.errorText());
            }
            
            return response.getResult();
        } catch (ServiceException e) {
            throw new IOException("RPC调用失败: " + e.getMessage(), e);
        }
    }

    /**
     * 除法 - 同步阻塞调用
     */
    public double divide(double num1, double num2) throws IOException {
        try {
            DivideRequest request = DivideRequest.newBuilder()
                    .setNum1(num1)
                    .setNum2(num2)
                    .build();
            
            RpcController controller = new SimpleRpcController();
            DivideResponse response = service.divide(controller, request);
            
            if (controller.failed()) {
                throw new RuntimeException("计算错误: " + controller.errorText());
            }
            
            if (!response.getError().isEmpty()) {
                throw new RuntimeException("计算错误: " + response.getError());
            }
            
            return response.getResult();
        } catch (ServiceException e) {
            throw new IOException("RPC调用失败: " + e.getMessage(), e);
        }
    }

    /**
     * 基于Socket的BlockingRpcChannel实现
     */
    private class SocketRpcChannel implements BlockingRpcChannel {
        @Override
        public Message callBlockingMethod(
                Descriptors.MethodDescriptor method,
                RpcController controller,
                Message request,
                Message responsePrototype) throws ServiceException {
            
            try {
                // 发送方法名
                writeString(out, method.getName());

                // 发送请求消息
                writeBytes(out, request.toByteArray());

                // 接收响应
                int responseLength = in.readInt();
                if (responseLength < 0) {
                    // 负数表示错误
                    byte[] errorBytes = new byte[-responseLength];
                    in.readFully(errorBytes);
                    String error = new String(errorBytes, "UTF-8");
                    controller.setFailed(error);
                    throw new ServiceException(error);
                }

                if (responseLength == 0) {
                    throw new ServiceException("收到空响应");
                }

                // 读取响应数据
                byte[] responseData = new byte[responseLength];
                in.readFully(responseData);

                // 解析响应消息
                return responsePrototype.getParserForType()
                        .parseFrom(responseData);

            } catch (IOException e) {
                throw new ServiceException("RPC调用失败: " + e.getMessage(), e);
            }
        }
    }

    /**
     * 向输出流写入字符串
     * 格式: [4字节长度][UTF-8字符串]
     */
    private void writeString(DataOutputStream out, String str) throws IOException {
        byte[] data = str.getBytes("UTF-8");
        out.writeInt(data.length);
        out.write(data);
        out.flush();
    }

    /**
     * 向输出流写入字节数组
     * 格式: [4字节长度][数据]
     */
    private void writeBytes(DataOutputStream out, byte[] data) throws IOException {
        out.writeInt(data.length);
        out.write(data);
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

    public static void main(String[] args) throws IOException {
        CalculatorClient client = new CalculatorClient("localhost", 50051);
        
        try {
            client.connect();
            
            // 测试加法
            double result1 = client.add(10, 5);
            System.out.println("10 + 5 = " + result1);

            // 测试减法
            double result2 = client.subtract(10, 5);
            System.out.println("10 - 5 = " + result2);

            // 测试乘法
            double result3 = client.multiply(10, 5);
            System.out.println("10 * 5 = " + result3);

            // 测试除法
            double result4 = client.divide(10, 5);
            System.out.println("10 / 5 = " + result4);

            // 测试除零错误
            try {
                client.divide(10, 0);
            } catch (RuntimeException e) {
                System.out.println("捕获到错误: " + e.getMessage());
            }
        } finally {
            client.shutdown();
        }
    }
}
