package io.metersphere.agent.service;
import java.util.*;
import java.nio.charset.StandardCharsets;
import io.metersphere.sdk.exception.MSException;
import org.springframework.stereotype.Service;
/** Packaged byte-for-byte copies of the browser download fixtures, validated by real parsers. */
@Service
public class AssetImportGuidanceService {
 public Map<String,Object> guidance(){
  var examples=new ArrayList<Map<String,Object>>();
  for(String name:List.of("测试数据-含表头案例.csv","测试数据-含表头案例.txt","测试数据-命名字段案例.json","业务资产-业务理解案例.md","业务资产-协议案例.json","公共配置-批量导入案例.json")){
   try(var input=AssetImportGuidanceService.class.getResourceAsStream("/asset-import-examples/"+name)){
    if(input==null)throw new IllegalStateException();byte[] bytes=input.readAllBytes();
    examples.add(Map.of("fileName",name,"content",new String(bytes,StandardCharsets.UTF_8),"sha256",org.apache.commons.codec.digest.DigestUtils.sha256Hex(bytes)));
   }catch(Exception failure){throw new MSException("导入案例暂不可用，请稍后重试");}
  }
  return Map.of("examples",examples,"maxDataBytes",DataAssetLimits.MAX_BYTES,"maxDataRows",DataAssetLimits.MAX_ROWS,
   "dataFormats",List.of("CSV","JSON","TXT","XLS","XLSX"),"headerModes",List.of("NONE","FIRST_ROW"),
   "rules",List.of("案例仅用于说明格式，不代表真实业务数据或已确认规则。","CSV/TXT含表头案例上传时选择FIRST_ROW；TXT逗号分列采用同一CSV解析规则；100000行限制包含表头。","JSON对象数组已有字段名，请选择NONE；前导零编号必须使用字符串。","CSV包含逗号、引号或换行的单元格必须加双引号；单元格内双引号写为两个双引号。","业务资产支持Markdown或schemaVersion=1.0协议JSON；上传时使用当前组织上下文和新的稳定幂等标识。","公共配置批量导入使用1至100项JSON数组；name/systemKey/environmentKey/kind/expectedVersion按案例填写；不要在普通配置中放入敏感凭据。","使用data_asset.manage preview_upload调用真实解析器核对表头和字段后再上传；预览不写资产。"));
 }
}
