package io.metersphere.agent.security;

/** Reject credential-shaped content before storing business documents, events or audit reasons. */
public final class BusinessAssetSafety {
  private BusinessAssetSafety() {}

  public static boolean containsSecret(String value) {
    return value != null
        && (AgentSensitiveDataSanitizer.containsSensitive(value)
            || value.matches("(?s).*(?:密码|口令|密钥|私钥)\\s*[:：=]\\s*[^\\s]+.*")
            || value.matches("(?is).*(?:private[-_]?key\\s*[:=]\\s*[^\\s,;]+|-----BEGIN [A-Z ]*PRIVATE KEY).*")
            || value.matches("(?is).*https?://[^\\s/@]+:[^\\s/@]+@.*"));
  }
  /** Returns only a field path; never includes the rejected value. */
  public static java.util.Optional<String> secretPath(Object value) {return secretPath(value,"request",0);}
  private static java.util.Optional<String> secretPath(Object value,String path,int depth) {
    if(depth>16)return java.util.Optional.of(path);
    if(value instanceof java.util.Map<?,?> map) {
      for(var entry:map.entrySet()) {
        String key=String.valueOf(entry.getKey());String next=(path+"."+key).substring(0,Math.min(500,path.length()+1+key.length()));
        if(key.matches("(?i)password|passwd|token|access[-_]?token|authorization|cookie|set-cookie|secret|api[-_]?key|private[-_]?key|owner[-_]?key|lease[-_]?token|resume[-_]?token|密码|口令|密钥") && entry.getValue()!=null && !String.valueOf(entry.getValue()).isBlank())return java.util.Optional.of(next);
        var found=secretPath(entry.getValue(),next,depth+1);if(found.isPresent())return found;
      }
    }else if(value instanceof java.util.List<?> list) {
      for(int i=0;i<list.size();i++){var found=secretPath(list.get(i),path+"["+i+"]",depth+1);if(found.isPresent())return found;}
    }else if(value instanceof String text && containsSecret(text))return java.util.Optional.of(path);
    return java.util.Optional.empty();
  }
}
