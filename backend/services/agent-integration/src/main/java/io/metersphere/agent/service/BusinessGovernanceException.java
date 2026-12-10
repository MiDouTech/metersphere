package io.metersphere.agent.service;

import io.metersphere.sdk.exception.MSException;

/** Only static, user-safe messages are accepted by this application boundary. */
public class BusinessGovernanceException extends MSException {
  private final String code;
  private String rootType;
  private String fieldPath;
  private String traceId;
  public String traceId() { return traceId; }
  public BusinessGovernanceException withTraceId(String trace) { this.traceId=trace; return this; }
  public BusinessGovernanceException atField(String path) {this.fieldPath=path!=null&&path.length()<=500&&path.matches("[A-Za-z0-9_.\\[\\]-]+")?path:"request";return this;}
  public java.util.Map<String,Object> details(){return fieldPath==null?java.util.Map.of():java.util.Map.of("path",fieldPath);}

  public BusinessGovernanceException(String code, String message) {
    super(message);
    this.code = code;
  }

  public String code() {
    return code;
  }

  public BusinessGovernanceException(String code, String message, Throwable cause) {
    this(code, message);
    this.rootType = cause.getClass().getSimpleName().replaceAll("[^A-Za-z0-9_$]", "");
  }

  public String rootType() {
    return rootType;
  }
}
