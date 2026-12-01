package io.metersphere.agent.service;

import io.metersphere.agent.security.BusinessAssetSafety;
import java.util.*;

/** Strict document schema; historical branch documents remain independent. */
public final class BusinessKnowledgeDocument {
 private BusinessKnowledgeDocument() {}
 public static boolean matches(Map<String,Object> k) { return k != null && (k.containsKey("title") || k.containsKey("process") || k.containsKey("operations")); }
 public static Map<String,Object> validate(Map<String,Object> k) {
  List<Map<String,String>> e=new ArrayList<>();
  if(k == null || size(k,0) > 500000){error(e,"knowledge","CAPACITY");return Map.of("valid",false,"errors",e,"warnings",List.of());}
  fields(k,Set.of("title","process","businessScope","businessGoal","preconditions","operations","relatedProcesses","businessRules"),"knowledge",e);
  for(String f:List.of("title","process","businessScope","businessGoal")) text(k.get(f),"knowledge."+f,f.equals("title")?255:10000,true,e);
  for(String f:List.of("preconditions","businessRules")) for(Object x:list(k.get(f),"knowledge."+f,0,200,e)) text(x,"knowledge."+f,10000,true,e);
  Set<String> ops=new HashSet<>(); int i=0;
  for(Object x:list(k.get("operations"),"knowledge.operations",1,200,e)) {String p="knowledge.operations["+i+++"]"; if(!(x instanceof Map<?,?> m)){error(e,p,"TYPE");continue;} fields(m,Set.of("operationKey","title","description","steps"),p,e);key(m.get("operationKey"),ops,p,e);text(m.get("title"),p+".title",255,true,e);if(m.containsKey("description"))text(m.get("description"),p+".description",10000,false,e);Set<String> steps=new HashSet<>();int j=0;
   for(Object y:list(m.get("steps"),p+".steps",1,200,e)){String q=p+".steps["+j+++"]";if(!(y instanceof Map<?,?> s)){error(e,q,"TYPE");continue;}fields(s,Set.of("stepKey","title","content","expectedCheckpoint"),q,e);key(s.get("stepKey"),steps,q,e);text(s.get("title"),q+".title",255,true,e);text(s.get("content"),q+".content",10000,true,e);if(s.containsKey("expectedCheckpoint"))text(s.get("expectedCheckpoint"),q+".expectedCheckpoint",10000,false,e);}
  }
  i=0;for(Object x:list(k.get("relatedProcesses"),"knowledge.relatedProcesses",0,100,e)){String p="knowledge.relatedProcesses["+i+++"]";if(!(x instanceof Map<?,?> m)){error(e,p,"TYPE");continue;}fields(m,Set.of("assetId","versionId","description"),p,e);text(m.get("assetId"),p+".assetId",64,true,e);if(m.containsKey("versionId"))text(m.get("versionId"),p+".versionId",64,true,e);if(m.containsKey("description"))text(m.get("description"),p+".description",1000,false,e);}
  return Map.of("valid",e.isEmpty(),"errors",e,"warnings",List.of());
 }
 // Bounded JSON character accounting avoids allocating a serialized oversized document.
 private static long size(Object v,int depth){
  if(depth>12)return 500001;
  long n=0;
  if(v instanceof Map<?,?> m){n=2;for(var entry:m.entrySet()){n+=size(entry.getKey(),depth+1)+size(entry.getValue(),depth+1)+2;if(n>500000)return n;}}
  else if(v instanceof List<?> l){n=2;for(Object x:l){n+=size(x,depth+1)+1;if(n>500000)return n;}}
  else if(v instanceof String s){n=2;for(int i=0;i<s.length();i++){char c=s.charAt(i);n+=c<32?6:(c=='"'||c=='\\'?2:1);if(n>500000)return n;}}
  else n=String.valueOf(v).length();
  return n;
 }
 private static void fields(Map<?,?> m,Set<String> allowed,String p,List<Map<String,String>> e){for(Object x:m.keySet())if(!(x instanceof String) || !allowed.contains(x))error(e,p+"."+x,"UNKNOWN_FIELD");}
 private static void text(Object v,String p,int max,boolean required,List<Map<String,String>> e){if(!(v instanceof String s)){error(e,p,"TYPE");return;}if(s.length()>max || required&&s.isBlank())error(e,p,"CAPACITY");if(BusinessAssetSafety.containsSecret(s)||s.matches("(?is).*(?:password|passwd|secret|authorization|accessToken|apiKey|privateKey)\\s*[:=]\\s*\\S+.*"))error(e,p,"SECRET");}
 private static List<?> list(Object v,String p,int min,int max,List<Map<String,String>> e){if(!(v instanceof List<?> l)){error(e,p,"TYPE");return List.of();}if(l.size()<min||l.size()>max){error(e,p,"CAPACITY");return List.of();}return l;}
 private static void key(Object v,Set<String> keys,String p,List<Map<String,String>> e){if(!(v instanceof String s)||!s.matches("[A-Za-z][A-Za-z0-9_-]{0,63}")||!keys.add(s))error(e,p,"KEY_FORMAT");}
 private static void error(List<Map<String,String>> e,String p,String c){e.add(Map.of("path",p,"code",c,"message","业务知识字段无效","suggestion","请检查字段类型、长度和内容"));}
 private static String esc(Object v){return String.valueOf(v).replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("[","\\[").replace("]","\\]").replace("`","\\`");}
 public static String render(Map<String,Object> k){BusinessKnowledgeContract.requireValid(k);StringBuilder b=new StringBuilder("# "+esc(k.get("title"))+"\n\n");for(String f:List.of("process","businessScope","businessGoal","preconditions"))section(b,switch(f){case "process"->"流程";case "businessScope"->"业务范围";case "businessGoal"->"业务目标";default->"前置条件";},k.get(f));b.append("## 操作分支\n\n");for(Object x:(List<?>)k.get("operations")){Map<?,?> m=(Map<?,?>)x;b.append("### ").append(esc(m.get("title"))).append("\n\n");if(m.containsKey("description"))b.append(esc(m.get("description"))).append("\n\n");int i=1;for(Object y:(List<?>)m.get("steps")){Map<?,?> s=(Map<?,?>)y;b.append("#### step ").append(i++).append(' ').append(esc(s.get("title"))).append("\n\n").append(esc(s.get("content"))).append("\n\n");if(s.containsKey("expectedCheckpoint"))b.append("检查点：").append(esc(s.get("expectedCheckpoint"))).append("\n\n");}}b.append("## 关联流程\n\n");for(Object x:(List<?>)k.get("relatedProcesses")){Map<?,?> m=(Map<?,?>)x;b.append("- 资产：").append(esc(m.get("assetId")));if(m.containsKey("versionId"))b.append("，版本：").append(esc(m.get("versionId")));if(m.containsKey("description"))b.append(" — ").append(esc(m.get("description")));b.append('\n');}section(b,"业务规则",k.get("businessRules"));return b.toString();}
 private static void section(StringBuilder b,String title,Object v){b.append("## ").append(title).append("\n\n");if(v instanceof List<?> l){for(Object x:l)b.append("- ").append(esc(x)).append('\n');}else b.append(esc(v));b.append("\n\n");}
}
