package com.library;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 智慧图书管理系统后端启动类
 */
@SpringBootApplication
@MapperScan({
        "com.library.user.mapper",
        "com.library.book.mapper",
        "com.library.booklist.mapper",
        "com.library.borrow.mapper",
        "com.library.notify.mapper",
        "com.library.ops.mapper",
        "com.library.recommend.mapper",
        "com.library.ai.chat.mapper",
        "com.library.ai.rag.mapper",
})
@EnableCaching
@EnableScheduling
@EnableAsync
public class LibraryApplication {
    public static void main(String[] args) {
        SpringApplication.run(LibraryApplication.class, args);
    }
}
