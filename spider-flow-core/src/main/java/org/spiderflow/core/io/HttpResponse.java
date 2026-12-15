package org.spiderflow.core.io;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONReader;
import org.jsoup.Connection.Response;
import org.jsoup.Jsoup;
import org.spiderflow.io.SpiderResponse;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;

/**
 * 响应对象包装类
 * @author Administrator
 *
 */
public class HttpResponse implements SpiderResponse{

	private final Response response;
	private final String headerCharset;
	private Charset overrideCharset;
	private byte[] savedBody;
	private String savedType;
	private Map<String, String> savedHeaders;
	private Map<String, String> savedCookies;

	private int statusCode;

	private String urlLink;

	private String htmlValue;

	private String titleName;

	private Object jsonValue;

	// 重放使用独立字节和响应元数据，避免反复读取网络流或共用可变的解析缓存
	private HttpResponse(HttpResponse source){
		response = null;
		headerCharset = source.headerCharset;
		overrideCharset = source.overrideCharset;
		statusCode = source.statusCode;
		urlLink = source.urlLink;
		savedType = source.getContentType();
		savedHeaders = new java.util.LinkedHashMap<>(source.getHeaders());
		savedCookies = new java.util.LinkedHashMap<>(source.getCookies());
		savedBody = source.getBytes().clone();
	}

	public synchronized HttpResponse detached(){
		return new HttpResponse(this);
	}

	public HttpResponse(Response response){
		super();
		this.response = response;
		this.headerCharset = response.charset();
		this.statusCode = response.statusCode();
		this.urlLink = response.url().toExternalForm();
	}
	
	@Override
	public int getStatusCode(){
		return statusCode;
	}

	@Override
	public synchronized String getTitle() {
		if(titleName == null){
			titleName = Jsoup.parse(getHtml()).title();
		}
		return titleName;
	}

	@Override
	public synchronized String getHtml(){
		if(htmlValue == null){
			byte[] bytes = getBytes();
			Charset charset = overrideCharset != null ? overrideCharset : detectCharset(bytes);
			htmlValue = new String(bytes, charset);
			if(htmlValue.startsWith("\uFEFF")){
				htmlValue = htmlValue.substring(1);
			}
		}
		return htmlValue;
	}

	private Charset detectCharset(byte[] bytes){
		if(headerCharset != null && !headerCharset.isBlank()){
			return pageCharset(Charset.forName(headerCharset));
		}
		String type = getContentType() == null ? "" : getContentType().toLowerCase(Locale.ROOT);
		if(!type.isBlank() && !type.contains("html") && !type.contains("xml")){
			return StandardCharsets.UTF_8;
		}
		// 只解析响应头部以识别 BOM、meta charset 和 http-equiv，保留原始网页源码
		try {
			ByteArrayInputStream head = new ByteArrayInputStream(bytes, 0, Math.min(bytes.length, 8192));
			return pageCharset(Jsoup.parse(head, null, "").charset());
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	// 部分旧站声明 GB2312，实际正文包含 GBK 扩展字符
	private static Charset pageCharset(Charset charset){
		return "GB2312".equalsIgnoreCase(charset.name()) ? Charset.forName("GB18030") : charset;
	}

	@Override
	public synchronized Object getJson(){
		if(jsonValue == null){
			jsonValue = JSON.parse(getHtml(), JSONReader.Feature.AllowUnQuotedFieldNames);
		}
		return jsonValue;
	}
	
	@Override
	public Map<String,String> getCookies(){
		return response == null ? savedCookies : response.cookies();
	}
	
	@Override
	public Map<String,String> getHeaders(){
		return response == null ? savedHeaders : response.headers();
	}
	
	@Override
	public byte[] getBytes(){
		return response == null ? savedBody : response.bodyAsBytes();
	}
	
	@Override
	public String getContentType(){
		return response == null ? savedType : response.contentType();
	}

	@Override
	public synchronized void setCharset(String charset) {
		overrideCharset = charset == null || charset.isBlank() ? null : Charset.forName(charset.trim());
		// 运行时切换编码后，所有派生值都应按原始字节重新计算
		htmlValue = null;
		titleName = null;
		jsonValue = null;
	}

	@Override
	public String getUrl() {
		return urlLink;
	}

	@Override
	public InputStream getStream() {
		return response == null ? new ByteArrayInputStream(savedBody) : response.bodyStream();
	}
}
