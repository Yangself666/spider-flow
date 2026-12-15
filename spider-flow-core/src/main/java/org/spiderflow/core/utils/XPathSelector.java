package org.spiderflow.core.utils;

import org.jsoup.helper.W3CDom;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.w3c.dom.NodeList;
import us.codecraft.xsoup.Xsoup;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** 数据提取和表达式共享的 XPath 节点选择器 */
public final class XPathSelector {

	private static final Pattern EXTENSION = Pattern.compile("/(?:(?:allText|tidyText|html|outerHtml|regex)\\(|text\\(\\d+\\))");
	private final Element root;
	private final W3CDom converter = new W3CDom().namespaceAware(false);
	private org.w3c.dom.Document document;

	public XPathSelector(Element root) {
		this.root = root;
	}

	public List<Node> select(String rule, boolean first) {
		rule = rule.trim();
		// 单值提取时合并首个元素的后代文本，保留被多个 span 分隔的完整标题
		String suffix = "//text()";
		boolean fullText = first && rule.endsWith(suffix) && rule.length() > suffix.length() && !rule.contains("|");
		if(fullText){
			rule = rule.substring(0, rule.length() - suffix.length());
		}
		List<Node> matches = new ArrayList<>();
		// 历史流程的 Xsoup 扩展仅返回字符串，标准规则的语法错误直接抛给调用方
		if(EXTENSION.matcher(rule).find()){
			for(String value : Xsoup.select(root, rule).list()){
				matches.add(new TextNode(value));
				if(first){
					break;
				}
			}
			return matches;
		}
		if(document == null){
			document = converter.fromJsoup(queryRoot());
		}
		NodeList nodes = converter.selectXpath(rule, converter.contextNode(document));
		for(int i = 0; i < nodes.getLength(); i++){
			org.w3c.dom.Node node = nodes.item(i);
			// 属性没有对应的 Jsoup 源节点，单独保留属性值
			if(node.getNodeType() == org.w3c.dom.Node.ATTRIBUTE_NODE){
				matches.add(new TextNode(node.getNodeValue()));
			}else if(node.getUserData(W3CDom.SourceProperty) instanceof Node source){
				matches.add(fullText && source instanceof Element element ? new TextNode(element.text()) : source);
			}
			if(first && !matches.isEmpty()){
				break;
			}
		}
		return matches;
	}

	private Element queryRoot() {
		if(root instanceof Document){
			if(root.childrenSize() == 1){
				return root;
			}
			// XML 片段可能为空或有多个顶级节点，转换为 W3C 文档时需要一个共同的根
			Element fragment = new Element("fragment");
			fragment.appendChildren(root.childNodesCopy());
			return fragment;
		}
		// 限定当前元素的查询范围，避免循环中的 // 跨到同一页面的其他记录
		return root.parent() == null ? root : root.clone();
	}

	public static String value(Node node) {
		return node instanceof TextNode text ? text.getWholeText() : node.outerHtml();
	}
}
