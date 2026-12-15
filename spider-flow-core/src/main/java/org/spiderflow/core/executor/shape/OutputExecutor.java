package org.spiderflow.core.executor.shape;

import com.alibaba.druid.pool.DruidDataSource;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.apache.ibatis.jdbc.SQL;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spiderflow.context.SpiderContext;
import org.spiderflow.core.serializer.FastJsonSerializer;
import org.spiderflow.core.utils.DataSourceUtils;
import org.spiderflow.core.utils.ExpressionUtils;
import org.spiderflow.executor.ShapeExecutor;
import org.spiderflow.io.SpiderResponse;
import org.spiderflow.listener.SpiderListener;
import org.spiderflow.model.SpiderNode;
import org.spiderflow.model.SpiderOutput;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.io.*;
import java.util.*;

/**
 * 输出执行器
 * @author Administrator
 *
 */
@Component
public class OutputExecutor implements ShapeExecutor, SpiderListener {

	public static final String OUTPUT_ALL = "output-all";

	public static final String OUTPUT_NAME = "output-name";

	public static final String OUTPUT_VALUE = "output-value";

	public static final String DATASOURCE_ID = "datasourceId";

	public static final String OUTPUT_DATABASE = "output-database";

	public static final String OUTPUT_CSV = "output-csv";

	public static final String TABLE_NAME = "tableName";

	public static final String DATABASE_WRITE_MODE = "databaseWriteMode";

	public static final String DATABASE_UPDATE_COLUMNS = "databaseUpdateColumns";

	public static final String CSV_NAME = "csvName";

	public static final String CSV_ENCODING = "csvEncoding";

	private static Logger logger = LoggerFactory.getLogger(OutputExecutor.class);

	/**
	 * 输出CSVPrinter节点变量
	 */
	private final Map<String, CSVPrinter> cachePrinter = new java.util.concurrent.ConcurrentHashMap<>();

	@Override
	public void execute(SpiderNode node, SpiderContext context, Map<String,Object> variables) {
		SpiderOutput output = new SpiderOutput();
		output.setNodeName(node.getNodeName());
		output.setNodeId(node.getNodeId());
		boolean outputAll = "1".equals(node.getStringJsonValue(OUTPUT_ALL));
		boolean databaseFlag = "1".equals(node.getStringJsonValue(OUTPUT_DATABASE));
		boolean csvFlag = "1".equals(node.getStringJsonValue(OUTPUT_CSV));
		if (outputAll) {
			outputAll(output, variables);
		}
		List<Map<String, String>> outputs = node.getListJsonValue(OUTPUT_NAME, OUTPUT_VALUE);
		Map<String, Object> outputData = null;
		if (databaseFlag || csvFlag) {
			outputData = new HashMap<>(outputs.size());
		}
		for (Map<String, String> item : outputs) {
			Object value = null;
			String outputValue = item.get(OUTPUT_VALUE);
			String outputName = item.get(OUTPUT_NAME);
			try {
				value = ExpressionUtils.execute(outputValue, variables);
				context.pause(node.getNodeId(),"common",outputName,value);
				logger.debug("输出{}={}", outputName,value);
			} catch (Exception e) {
				if(databaseFlag){
					throw new IllegalStateException("数据库字段「" + outputName + "」取值失败", e);
				}
				logger.error("输出{}出错，异常信息：{}", outputName,e);
			}
			output.addOutput(outputName, value);
			if ((databaseFlag || csvFlag) && value != null) {
				outputData.put(outputName, value.toString());
			}
		}
		if(databaseFlag){
			String required = node.getStringJsonValue("requiredColumns", "");
			for(String column : required.split("[,，]")){
				column = column.trim();
				if(!column.isEmpty() && NodeValues.empty(outputData.get(column))){
					throw new IllegalArgumentException("入库必填字段为空：" + column);
				}
			}
			String dsId = node.getStringJsonValue(DATASOURCE_ID);
			String tableName = node.getStringJsonValue(TABLE_NAME);
			if (StringUtils.isBlank(dsId)) {
				throw new IllegalArgumentException("数据源ID为空");
			} else if (StringUtils.isBlank(tableName)) {
				throw new IllegalArgumentException("表名为空");
			} else {
				if(context.previewWrites()){
					logger.info("测试预览，跳过写入表 {}，字段 {}", tableName, outputData.keySet());
					output.addOutput("数据库预览", tableName);
				}else{
					outputDB(node, dsId, tableName, outputData);
				}
			}
		}
		if (csvFlag) {
			String csvName = node.getStringJsonValue(CSV_NAME);
			if(context.previewWrites()){
				logger.info("测试预览，跳过写入 CSV {}", csvName);
				output.addOutput("CSV 预览", csvName);
			}else{
				outputCSV(node, context, csvName, outputData);
			}
		}
		context.addOutput(output);
	}

	/**
	 * 输出所有参数
	 * @param output
	 * @param variables
	 */
	private void outputAll(SpiderOutput output,Map<String,Object> variables){
		for (Map.Entry<String, Object> item : variables.entrySet()) {
			Object value = item.getValue();
			if (value instanceof SpiderResponse) {
				SpiderResponse resp = (SpiderResponse) value;
				output.addOutput(item.getKey() + ".html", resp.getHtml());
				continue;
			}
			//去除不输出的信息
			if ("ex".equals(item.getKey())) {
				continue;
			}
			//去除不能序列化的参数
			try {
				FastJsonSerializer.toDisplayJson(value);
			} catch (Exception e) {
				e.printStackTrace();
				continue;
			}
			//输出信息
			output.addOutput(item.getKey(), item.getValue());
		}
	}

	private void outputDB(SpiderNode node, String databaseId, String tableName, Map<String, Object> data) {
		if (data == null || data.isEmpty()) {
			return;
		}
		DruidDataSource dataSource = (DruidDataSource) DataSourceUtils.getDataSource(databaseId);
		JdbcTemplate template = new JdbcTemplate(dataSource);
		String mode = node.getStringJsonValue(DATABASE_WRITE_MODE, "insert");
		List<Object> params = new ArrayList<>(data.size());
		SQL sql = new SQL();
		//设置表名
		sql.INSERT_INTO(tableName);
		data.forEach((column, value) -> {
			sql.VALUES(column, "?");
			params.add(value);
		});
		String statement = sql.toString();
		if("update".equals(mode)){
			statement += duplicateKeyUpdate(node, dataSource, data, params);
		}
		try {
			template.update(statement, params.toArray());
		} catch (Exception e) {
			if("skip".equals(mode) && e instanceof DuplicateKeyException){
				logger.debug("目标表{}存在重复键，跳过插入", tableName);
				return;
			}
			logger.error("执行sql出错,异常信息:{}", e.getMessage(), e);
			ExceptionUtils.wrapAndThrow(e);
		}
	}

	private String duplicateKeyUpdate(SpiderNode node, DruidDataSource dataSource, Map<String, Object> data,
			List<Object> params) {
		String driver = dataSource.getDriverClassName();
		if(!"com.mysql.cj.jdbc.Driver".equals(driver) && !"org.mariadb.jdbc.Driver".equals(driver)){
			throw new IllegalArgumentException("冲突时更新模式适用于 MySQL 或 MariaDB 数据源");
		}
		String[] columns = StringUtils.split(node.getStringJsonValue(DATABASE_UPDATE_COLUMNS), ",");
		if(columns == null || columns.length == 0){
			throw new IllegalArgumentException("请输入冲突时更新的列名");
		}
		Set<String> assignments = new LinkedHashSet<>();
		for (String configuredColumn : columns) {
			String column = configuredColumn.trim();
			if(!column.matches("[\\p{L}_][\\p{L}\\p{N}_$]*")){
				throw new IllegalArgumentException("无效的更新列名：" + column);
			}
			if(data.containsKey(column) && assignments.add("`" + column + "` = ?")){
				params.add(data.get(column));
			}
		}
		if(assignments.isEmpty()){
			// 本次没有需要覆盖的值，冲突时保留原记录
			String column = columns[0].trim();
			assignments.add("`" + column + "` = `" + column + "`");
		}
		return " ON DUPLICATE KEY UPDATE " + String.join(", ", assignments);
	}

	private void outputCSV(SpiderNode node, SpiderContext context, String csvName, Map<String, Object> data) {
		if (data == null || data.isEmpty()) {
			return;
		}
		String key = context.getId() + "-" + node.getNodeId();
		CSVPrinter printer = cachePrinter.get(key);
		List<String> records = new ArrayList<>(data.size());
		String[] headers = data.keySet().toArray(new String[data.size()]);
		try {
			if (printer == null) {
				synchronized (cachePrinter) {
					printer = cachePrinter.get(key);
					if (printer == null) {
						CSVFormat format = CSVFormat.DEFAULT.withHeader(headers);
						FileOutputStream os = new FileOutputStream(csvName);
						String csvEncoding = node.getStringJsonValue(CSV_ENCODING);
						if ("UTF-8BOM".equals(csvEncoding)) {
							csvEncoding = csvEncoding.substring(0, 5);
							byte[] bom = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
							os.write(bom);
							os.flush();
						}
						OutputStreamWriter osw = new OutputStreamWriter(os, csvEncoding);
						printer = new CSVPrinter(osw, format);
						cachePrinter.put(key, printer);
					}
				}
			}
			for (int i = 0; i < headers.length; i++) {
				records.add(data.get(headers[i]).toString());
			}
			synchronized (cachePrinter) {
				printer.printRecord(records);
			}
		} catch (IOException e) {
			logger.error("文件输出错误,异常信息:{}", e.getMessage(), e);
			ExceptionUtils.wrapAndThrow(e);
		}
	}

	@Override
	public String supportShape() {
		return "output";
	}

	@Override
	public void beforeStart(SpiderContext context) {

	}

	@Override
	public void afterEnd(SpiderContext context) {
		// 每次运行只释放自己创建的文件，避免调试窗口影响后台任务
		String prefix = context.getId() + "-";
		IOException failure = null;
		for (var entry : cachePrinter.entrySet()) {
			if(entry.getKey().startsWith(prefix) && cachePrinter.remove(entry.getKey(), entry.getValue())){
				try {
					entry.getValue().close();
				} catch (IOException e) {
					if(failure == null){
						failure = e;
					}else{
						failure.addSuppressed(e);
					}
				}
			}
		}
		if(failure != null){
			throw new UncheckedIOException("关闭 CSV 文件失败", failure);
		}
	}
}
