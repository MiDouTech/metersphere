package io.metersphere.functional.xmind.parser;

import io.metersphere.functional.xmind.pojo.JsonRootBean;
import io.metersphere.sdk.exception.MSException;
import io.metersphere.sdk.util.JSON;
import io.metersphere.sdk.util.Translator;
import org.apache.commons.compress.archivers.ArchiveException;
import org.dom4j.DocumentException;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * @Description 解析主体
 */
public class XMindParser {
    public static final String CONTENT_JSON = "content.json";
    public static final String CONTENT_XML = "content.xml";
    public static final String COMMENTS_XML = "comments.xml";

    /**
     * 解析脑图文件，返回content整合后的内容
     *
     */
    public static List<String> parseJson(MultipartFile multipartFile) throws IOException {
        if (multipartFile == null || multipartFile.isEmpty()) {
            throw new MSException (Translator.get("incorrect_format"));
        }
        try (InputStream input = multipartFile.getInputStream()) {
            return parseContents(ZipUtils.getContents(input, multipartFile.getSize()));
        } catch (Exception e) {
            throw new MSException (e.getMessage());
        }
    }

    public static List<JsonRootBean> parseObject(MultipartFile multipartFile) throws DocumentException, ArchiveException, IOException {
        List<String> contents = parseJson(multipartFile);
        return contentsToBeans(contents);
    }

    /**
     * 从本地临时文件解析（预览下载后使用，不走 MultipartFile）
     */
    public static List<JsonRootBean> parseObject(File file) throws DocumentException, ArchiveException, IOException {
        if (file == null || !file.exists()) {
            throw new MSException(Translator.get("incorrect_format"));
        }
        try {
            return contentsToBeans(parseContents(ZipUtils.getContents(file)));
        } catch (Exception e) {
            throw new MSException(e);
        }
    }

    private static List<String> parseContents(Map<String, String> contents)
            throws IOException, DocumentException {
        if (contents.containsKey(CONTENT_JSON)) {
            return getXMindZenContent(contents);
        }
        if (contents.containsKey(CONTENT_XML)) {
            return getXMindLegacyContent(contents);
        }
        throw new MSException(Translator.get("incorrect_format"));
    }

    private static List<JsonRootBean> contentsToBeans(List<String> contents) {
        List<JsonRootBean> jsonRootBeans = new ArrayList<>();
        if (contents != null) {
            for (String content : contents) {
                JsonRootBean jsonRootBean = JSON.parseObject(content, JsonRootBean.class);
                jsonRootBeans.add(jsonRootBean);
            }
        }
        return jsonRootBeans;
    }


    /**
     * 解析xmind zen 格式的文件
     * @param contents 压缩包内受限读取的内容
     */
    public static List<String> getXMindZenContent(Map<String, String> contents) {
        String content = contents.get(CONTENT_JSON);
        return XMindZen.getContent(content);
    }

    /**
     * 解析正常xmind 格式的文件
     * @param contents 压缩包内受限读取的内容
     */
    public static List<String> getXMindLegacyContent(Map<String, String> contents)
            throws IOException, DocumentException {
        String contentXml = contents.get(CONTENT_XML);
        String commentsXml = contents.get(COMMENTS_XML);

        return XMindLegacy.getContent(contentXml, commentsXml);
    }
}
