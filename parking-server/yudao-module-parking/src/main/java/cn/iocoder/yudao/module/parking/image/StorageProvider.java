package cn.iocoder.yudao.module.parking.image;

import org.springframework.core.io.Resource;

import java.io.IOException;

public interface StorageProvider {
    void store(String key, byte[] content) throws IOException;
    Resource open(String key) throws IOException;
    void remove(String key) throws IOException;
}
