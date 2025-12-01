package com.wzg.idempotency.other;

import java.io.IOException;


/**
 * 好处就是线程隔离，如果使用共享变量的话如果线程修改了，其他线程受影响
 */
public class InheritableThreadLocalTest {

    public static void main(String[] args) throws IOException {

        InheritableThreadLocal<String> stringInheritableThreadLocal = new InheritableThreadLocal<>();

        stringInheritableThreadLocal.set("父线程的值");


        Runnable runnable = () -> {
            System.out.println("子线程的值：" + stringInheritableThreadLocal.get());
        };

        new Thread(runnable).start();



        InheritableThreadLocal<String> context = new InheritableThreadLocal<>();

// 线程1
        new Thread(() -> {
            context.set("value1");  // 设置
            // ... 其他操作
            String v = context.get();  // 永远是 "value1"，不受其他线程影响
            System.out.println(v);
        }).start();

// 线程2（同时运行）
        new Thread(() -> {
            context.set("value2");  // 设置自己的值
            String v = context.get();  // 得到 "value2"
            System.out.println(v);
        }).start();

// 结果：两个线程互不干扰，各自有独立的值

        System.in.read();
    }
}
