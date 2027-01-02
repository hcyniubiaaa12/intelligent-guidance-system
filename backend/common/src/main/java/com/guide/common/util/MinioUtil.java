package com.guide.common.util;

import com.guide.common.config.MinioProperties;
import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.GetPresignedObjectUrlArgs;
import io.minio.ListObjectsArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.Result;
import io.minio.http.Method;
import io.minio.messages.Item;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * MinIO 工具类：桶存在判断、创建桶、上传、删除、预签名 URL。
 */
@Slf4j
@Component
public class MinioUtil {

    private final MinioClient client;

    @Getter
    private final String defaultBucket;

    public MinioUtil(MinioProperties properties) {
        this.client = MinioClient.builder()
                .endpoint(properties.getEndpoint())
                .credentials(properties.getAccessKey(), properties.getSecretKey())
                .build();
        this.defaultBucket = properties.getBucket();
    }

    /** 判断桶是否存在 */
    public boolean bucketExists(String bucket) {
        try {
            return client.bucketExists(BucketExistsArgs.builder().bucket(bucket).build());
        } catch (Exception e) {
            throw new RuntimeException("判断桶是否存在失败: " + bucket, e);
        }
    }

    /** 桶不存在则创建 */
    public void createBucketIfAbsent(String bucket) {
        if (!bucketExists(bucket)) {
            try {
                client.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
                log.info("created bucket: {}", bucket);
            } catch (Exception e) {
                throw new RuntimeException("创建桶失败: " + bucket, e);
            }
        }
    }

    /**
     * 上传文件（桶不存在自动创建）。
     *
     * <p>{@code contentType} **允许为空**：multipart 的 part 不一定带 Content-Type
     * （浏览器与客户端都可能省掉），而 MinIO SDK 对它做非空校验，直接透传会抛
     * 「content type must not be null」——上游看到的是 1000 系统内部错误，与"文件有问题"毫无关系。
     * 空值回落 {@code application/octet-stream}：本系统的下载都经后端流式转发，
     * 存储类型只影响从 MinIO 裸取时的表现，不值得为它拦下一次上传。
     */
    public void upload(String bucket, String objectKey, InputStream stream, long size, String contentType) {
        try {
            createBucketIfAbsent(bucket);
            client.putObject(PutObjectArgs.builder()
                    .bucket(bucket)
                    .object(objectKey)
                    .stream(stream, size, -1)
                    .contentType(contentTypeOrDefault(contentType))
                    .build());
        } catch (Exception e) {
            throw new RuntimeException("上传文件失败: " + bucket + "/" + objectKey, e);
        }
    }

    /** 上传到默认桶 */
    public void upload(String objectKey, InputStream stream, long size, String contentType) {
        upload(defaultBucket, objectKey, stream, size, contentType);
    }

    /** 空 contentType 的回落值（见 {@link #upload(String, String, InputStream, long, String)} 的说明） */
    static String contentTypeOrDefault(String contentType) {
        return StringUtils.hasText(contentType) ? contentType : "application/octet-stream";
    }

    /**
     * 下载文件（返回流，**调用方负责关闭**）。
     *
     * <p>入库流水线靠它取原文：解析重试与重新入库读的都是 MinIO 里的原文件
     * （系统没有「替换文件」这个操作，见 `docs/architecture/链路B-知识库入库.md`）。
     */
    public InputStream download(String bucket, String objectKey) {
        try {
            return client.getObject(GetObjectArgs.builder().bucket(bucket).object(objectKey).build());
        } catch (Exception e) {
            throw new RuntimeException("下载文件失败: " + bucket + "/" + objectKey, e);
        }
    }

    /** 从默认桶下载文件（调用方负责关闭流） */
    public InputStream download(String objectKey) {
        return download(defaultBucket, objectKey);
    }

    /** 删除文件 */
    public void remove(String bucket, String objectKey) {
        try {
            client.removeObject(RemoveObjectArgs.builder().bucket(bucket).object(objectKey).build());
        } catch (Exception e) {
            throw new RuntimeException("删除文件失败: " + bucket + "/" + objectKey, e);
        }
    }

    /** 从默认桶删除文件 */
    public void remove(String objectKey) {
        remove(defaultBucket, objectKey);
    }

    /** 列出默认桶指定前缀下的全部对象键（用于清理文档派生的图片资源） */
    public List<String> listKeys(String prefix) {
        if (!StringUtils.hasText(prefix)) {
            return List.of();
        }
        try {
            List<String> keys = new ArrayList<>();
            Iterable<Result<Item>> results = client.listObjects(ListObjectsArgs.builder()
                    .bucket(defaultBucket)
                    .prefix(prefix)
                    .recursive(true)
                    .build());
            for (Result<Item> result : results) {
                Item item = result.get();
                if (item != null && StringUtils.hasText(item.objectName())) {
                    keys.add(item.objectName());
                }
            }
            return keys;
        } catch (Exception e) {
            throw new RuntimeException("列出文件失败: " + defaultBucket + "/" + prefix, e);
        }
    }

    /** 删除默认桶指定前缀下的全部对象（返回删除数） */
    public int removePrefix(String prefix) {
        List<String> keys = listKeys(prefix);
        for (String key : keys) {
            remove(defaultBucket, key);
        }
        return keys.size();
    }

    /** 获取预签名访问 URL（默认 1 小时有效） */
    public String presignedUrl(String bucket, String objectKey) {
        try {
            return client.getPresignedObjectUrl(GetPresignedObjectUrlArgs.builder()
                    .method(Method.GET)
                    .bucket(bucket)
                    .object(objectKey)
                    .expiry(1, TimeUnit.HOURS)
                    .build());
        } catch (Exception e) {
            throw new RuntimeException("获取预签名 URL 失败: " + bucket + "/" + objectKey, e);
        }
    }
}
