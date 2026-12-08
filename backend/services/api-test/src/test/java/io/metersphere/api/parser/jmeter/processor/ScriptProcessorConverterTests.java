package io.metersphere.api.parser.jmeter.processor;

import io.metersphere.api.dto.ApiParamConfig;
import io.metersphere.api.parser.jmeter.constants.JmeterProperty;
import io.metersphere.project.api.processor.ScriptProcessor;
import io.metersphere.project.constants.ScriptLanguageType;
import io.metersphere.project.dto.CommonScriptInfo;
import io.metersphere.sdk.exception.MSException;
import org.apache.jmeter.protocol.java.sampler.JSR223Sampler;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ScriptProcessorConverterTests {

    @Test
    void resolvedCommonScriptBodyIsValidated() {
        ScriptProcessor processor = commonScript(ScriptLanguageType.PYTHON, "os.system('id')");

        assertThrows(MSException.class,
                () -> ScriptProcessorConverter.parse(new JSR223Sampler(), processor, new ApiParamConfig()));
    }

    @Test
    void legitimateCommonScriptStillReachesSampler() {
        ScriptProcessor processor = commonScript(ScriptLanguageType.GROOVY, "vars.put('result', 'ok')");
        JSR223Sampler sampler = new JSR223Sampler();

        ScriptProcessorConverter.parse(sampler, processor, new ApiParamConfig());

        assertEquals("vars.put('result', 'ok')",
                sampler.getProperty(JmeterProperty.SCRIPT).getStringValue());
        assertEquals("groovy", sampler.getProperty(JmeterProperty.SCRIPT_LANGUAGE).getStringValue());
    }

    private ScriptProcessor commonScript(ScriptLanguageType language, String script) {
        CommonScriptInfo commonScript = new CommonScriptInfo();
        commonScript.setId("common-script");
        commonScript.setName("common-script");
        commonScript.setScriptLanguage(language.name());
        commonScript.setScript(script);

        ScriptProcessor processor = new ScriptProcessor();
        processor.setName("script-step");
        processor.setProjectId("project");
        processor.setScriptLanguage(ScriptLanguageType.GROOVY.name());
        processor.setScript("placeholder");
        processor.setEnableCommonScript(true);
        processor.setCommonScriptInfo(commonScript);
        return processor;
    }
}
