package org.spiderflow.controller;

import org.spiderflow.common.CURDController;
import org.spiderflow.core.mapper.VariableMapper;
import org.spiderflow.core.expression.ExpressionGlobalVariables;
import java.util.List;
import org.spiderflow.core.model.Variable;
import org.spiderflow.core.service.VariableService;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/variable")
public class VariableController extends CURDController<VariableService, VariableMapper, Variable> {

	@RequestMapping("/names")
	public List<String> names(){
		return ExpressionGlobalVariables.getVariables().keySet().stream().sorted().toList();
	}
}
