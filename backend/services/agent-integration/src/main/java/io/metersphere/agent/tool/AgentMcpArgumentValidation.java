package io.metersphere.agent.tool;
import java.util.Map;
import io.metersphere.sdk.exception.MSException;
final class AgentMcpArgumentValidation {
 private AgentMcpArgumentValidation(){}
 static void validate(Map<String,Object> schema,Map<String,Object> args){
  try{var mapper=new com.fasterxml.jackson.databind.ObjectMapper();if(!com.github.fge.jsonschema.main.JsonSchemaFactory.byDefault().getJsonSchema(mapper.valueToTree(schema)).validateUnchecked(mapper.valueToTree(args)).isSuccess())throw new IllegalArgumentException();}
  catch(Exception e){throw new MSException("AGENT_VALIDATION_ERROR");}
 }
}
