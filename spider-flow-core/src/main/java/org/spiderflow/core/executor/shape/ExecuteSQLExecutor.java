package org.spiderflow.core.executor.shape;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spiderflow.Grammerable;
import org.spiderflow.context.SpiderContext;
import org.spiderflow.core.utils.DataSourceUtils;
import org.spiderflow.core.utils.ExpressionUtils;
import org.spiderflow.core.utils.ExtractUtils;
import org.spiderflow.executor.ShapeExecutor;
import org.spiderflow.model.Grammer;
import org.spiderflow.model.SpiderNode;
import org.spiderflow.model.SpiderOutput;
import org.springframework.jdbc.core.ArgumentPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Component;

import java.lang.reflect.Array;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SQL执行器
 *
 * @author jmxd
 */
@Component
public class ExecuteSQLExecutor implements ShapeExecutor, Grammerable {

	public static final String DATASOURCE_ID = "datasourceId";

	public static final String SQL = "sql";

	public static final String STATEMENT_TYPE = "statementType";

	public static final String STATEMENT_SELECT = "select";

	public static final String STATEMENT_SELECT_ONE = "selectOne";

	public static final String STATEMENT_SELECT_INT = "selectInt";

	public static final String STATEMENT_INSERT = "insert";

	public static final String STATEMENT_UPDATE = "update";

	public static final String STATEMENT_DELETE = "delete";
	public static final String SELECT_RESULT_STREAM = "isStream";
	public static final String STATEMENT_INSERT_PK = "insertofPk";
	
	private static final Pattern SQL_PARAMETER = Pattern.compile("#(.*?)#");

	private static final Logger logger = LoggerFactory.getLogger(ExecuteSQLExecutor.class);

	@Override
	public void execute(SpiderNode node, SpiderContext context, Map<String, Object> variables) {
		String resultName = NodeValues.output(node, "resultName", "rs");
		try {
			executeSql(node, context, variables, resultName);
		} catch (RuntimeException e) {
			// 参数求值和连接失败也要清空旧查询结果，只有成功查重才能返回 0
			if(STATEMENT_SELECT_INT.equals(node.getStringJsonValue(STATEMENT_TYPE))){
				variables.put(resultName, null);
			}
			throw e;
		}
	}

	private void executeSql(SpiderNode node, SpiderContext context, Map<String, Object> variables, String resultName) {
		String dsId = node.getStringJsonValue(DATASOURCE_ID);
		String sql = node.getStringJsonValue(SQL);
		if (StringUtils.isBlank(dsId)) {
			throw new IllegalArgumentException("数据源ID为空");
		} else if (StringUtils.isBlank(sql)) {
			throw new IllegalArgumentException("SQL 为空");
		} else {
			//把变量替换成占位符
			List<String> parameters = new ArrayList<>();
			List<Object> expandedValues = new ArrayList<>();
			if(sql.contains("#*")){
				sql = expandSqlParameters(sql, variables, parameters, expandedValues);
			}else{
				parameters.addAll(ExtractUtils.getMatchers(sql, "#(.*?)#", true));
				sql = sql.replaceAll("#(.*?)#", "?");
			}
			try {
				Object sqlObject = ExpressionUtils.execute(sql, variables);
				if(sqlObject == null || sqlObject.toString().isBlank()){
					throw new IllegalArgumentException("SQL 表达式结果为空");
				}
				sql = sqlObject.toString();
				context.pause(node.getNodeId(),"common",SQL,sql);
			} catch (Exception e) {
				logger.error("获取sql出错,异常信息:{}", e.getMessage(), e);
				ExceptionUtils.wrapAndThrow(e);
			}
			int size = parameters.size();
			Object[] params = expandedValues.isEmpty() ? new Object[size] : expandedValues.toArray();
			boolean hasList = false;
			int parameterSize = 0;
			//当参数中存在List或者数组时，认为是批量操作
			for (int i = 0; i < size; i++) {
				String expression = parameters.get(i);
				if(expression == null){
					continue;
				}
				Object parameter = ExpressionUtils.execute(expression, variables);
				if (parameter != null) {
					if (parameter instanceof List) {
						hasList = true;
						parameterSize = Math.max(parameterSize, ((List<?>) parameter).size());
					} else if (parameter.getClass().isArray()) {
						hasList = true;
						parameterSize = Math.max(parameterSize, Array.getLength(parameter));
					}
				}
				params[i] = parameter;
			}
			String statementType = node.getStringJsonValue(STATEMENT_TYPE);
			if(context.previewWrites()){
				if(!isQuery(statementType)){
					SpiderOutput preview = new SpiderOutput();
					preview.setNodeId(node.getNodeId());
					preview.setNodeName(node.getNodeName());
					preview.addOutput("SQL 预览", sql);
					context.addOutput(preview);
					variables.remove(resultName);
					logger.info("测试预览，跳过写入 SQL 和依赖写入结果的下游分支");
					return;
				}
				// 预览只放行单条 SELECT，避免将写入语句误配为查询
				String query = sql.strip().replaceFirst(";$", "");
				if(!query.matches("(?is)^select\\b.*") || query.contains(";") || query.contains("/*!")
						|| query.matches("(?is).*\\binto\\b.*")){
					throw new IllegalArgumentException("测试预览仅支持单条 SELECT 查询");
				}
			}
			JdbcTemplate template = new JdbcTemplate(DataSourceUtils.getDataSource(dsId));
			logger.debug("执行sql：{}", sql);
			if (STATEMENT_SELECT.equals(statementType)) {
				boolean isStream = "1".equals(node.getStringJsonValue(SELECT_RESULT_STREAM));
				try {
					if (isStream) {
						variables.put(resultName, template.queryForRowSet(sql, params));
					} else {
						variables.put(resultName, template.queryForList(sql, params));
					}
				} catch (Exception e) {
					variables.put(resultName, null);
					logger.error("执行sql出错,异常信息:{}", e.getMessage(), e);
					ExceptionUtils.wrapAndThrow(e);
				}
			} else if (STATEMENT_SELECT_ONE.equals(statementType)) {
				Map<String, Object> rs;
				try {
					rs = template.queryForMap(sql, params);
					variables.put(resultName, rs);
				} catch (Exception e) {
					variables.put(resultName, null);
					logger.error("执行sql出错,异常信息:{}", e.getMessage(), e);
					ExceptionUtils.wrapAndThrow(e);
				}
			} else if (STATEMENT_SELECT_INT.equals(statementType)) {
				Integer rs = template.queryForObject(sql, params, Integer.class);
				variables.put(resultName, rs);
			} else if (STATEMENT_UPDATE.equals(statementType) || STATEMENT_INSERT.equals(statementType) || STATEMENT_DELETE.equals(statementType)) {
				try {
					int updateCount = 0;
					if (hasList) {
						/*
						  批量操作时，将参数Object[]转化为List<Object[]>
						  当参数不为数组或List时，自动转为Object[]
						  当数组或List长度不足时，自动取最后一项补齐
						 */
						int[] rs = template.batchUpdate(sql, convertParameters(params, parameterSize));
						if (rs.length > 0) {
							updateCount = Arrays.stream(rs).sum();
						}
					} else {
						updateCount = template.update(sql, params);
					}
					variables.put(resultName, updateCount);
				} catch (Exception e) {
					logger.error("执行sql出错,异常信息:{}", e.getMessage(), e);
					variables.put(resultName, -1);
					ExceptionUtils.wrapAndThrow(e);
				}
			} else if(STATEMENT_INSERT_PK.equals(statementType)) {
				try {
					KeyHolder keyHolder = new GeneratedKeyHolder();
					final String insertSQL = sql;
					template.update(con -> {
						PreparedStatement ps = con.prepareStatement(insertSQL, Statement.RETURN_GENERATED_KEYS);
						new ArgumentPreparedStatementSetter(params).setValues(ps);
						return ps;
					}, keyHolder);
					variables.put(resultName, keyHolder.getKey().intValue());
				} catch (Exception e) {
					logger.error("执行sql出错,异常信息:{}", e.getMessage(), e);
					variables.put(resultName, -1);
					ExceptionUtils.wrapAndThrow(e);
				}
			}
		}
	}
	private boolean isQuery(String type){
		return STATEMENT_SELECT.equals(type) || STATEMENT_SELECT_ONE.equals(type) || STATEMENT_SELECT_INT.equals(type);
	}

	@Override
	public boolean allowExecuteNext(SpiderNode node, SpiderContext context, Map<String,Object> variables){
		return !context.previewWrites() || isQuery(node.getStringJsonValue(STATEMENT_TYPE));
	}

	private String expandSqlParameters(String sql, Map<String, Object> variables,
			List<String> parameters, List<Object> values) {
		Matcher matcher = SQL_PARAMETER.matcher(sql);
		StringBuilder statement = new StringBuilder();
		while(matcher.find()){
			String expression = matcher.group(1);
			if(!expression.startsWith("*")){
				parameters.add(expression);
				values.add(null);
				matcher.appendReplacement(statement, "?");
				continue;
			}
			Object collection = ExpressionUtils.execute(expression.substring(1), variables);
			List<?> items;
			if(collection == null){
				items = Collections.emptyList();
			}else if(collection instanceof Collection){
				items = new ArrayList<>((Collection<?>) collection);
			}else if(collection.getClass().isArray()){
				List<Object> array = new ArrayList<>(Array.getLength(collection));
				for(int i = 0; i < Array.getLength(collection); i++){
					array.add(Array.get(collection, i));
				}
				items = array;
			}else{
				throw new IllegalArgumentException("SQL 列表参数需要集合或数组");
			}
			// 空集合绑定一个 NULL，使 IN 条件保持有效且没有匹配记录
			if(items.isEmpty()){
				items = Collections.singletonList(null);
			}
			parameters.addAll(Collections.nCopies(items.size(), null));
			values.addAll(items);
			matcher.appendReplacement(statement, String.join(", ", Collections.nCopies(items.size(), "?")));
		}
		return matcher.appendTail(statement).toString();
	}

	private List<Object[]> convertParameters(Object[] params, int length) {
		List<Object[]> result = new ArrayList<>(length);
		int size = params.length;
		for (int i = 0; i < length; i++) {
			Object[] parameters = new Object[size];
			for (int j = 0; j < size; j++) {
				parameters[j] = getValue(params[j], i);
			}
			result.add(parameters);
		}
		return result;
	}

	private Object getValue(Object object, int index) {
		if (object == null) {
			return null;
		} else if (object instanceof List) {
			List<?> list = (List<?>) object;
			int size = list.size();
			if (size > 0) {
				return list.get(Math.min(list.size() - 1, index));
			}
		} else if (object.getClass().isArray()) {
			int size = Array.getLength(object);
			if (size > 0) {
				Array.get(object, Math.min(-1, index));
			}
		} else {
			return object;
		}
		return null;
	}

	@Override
	public String supportShape() {
		return "executeSql";
	}

	@Override
	public List<Grammer> grammers() {
		Grammer grammer = new Grammer();
		grammer.setComment("执行SQL结果");
		grammer.setFunction("rs");
		grammer.setReturns(Arrays.asList("List<Map<String,Object>>", "int"));
		return Collections.singletonList(grammer);
	}


}
