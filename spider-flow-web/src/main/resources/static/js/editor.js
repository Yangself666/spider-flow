var $ = layui.$;
var editor;
var flows;
var codeMirrorInstances = {};
var socket;
var version = 'lastest';
function renderCodeMirror(){
	codeMirrorInstances = {};
	$('[codemirror]').each(function(){
		var $dom = $(this);
		if($dom.attr("rendered") == 'true'){
			return;
		}
		$dom.attr("rendered",true)
		var cm = CodeMirror(this,{
			mode : 'spiderflow',	//语法
			theme : 'idea',	//设置样式
			placeholder : $dom.attr("placeholder"),
			value : $dom.attr('data-value') || '',
			scrollbarStyle : 'null',	//隐藏滚动条
		});
		initHint(cm);
		if($dom.hasClass('layui-input-block')){
			$dom.addClass('expandable-code-editor');
			var $expand = $('<button type="button" class="layui-btn layui-btn-primary btn-expand-editor" title="放大编辑" aria-label="放大编辑"><i class="layui-icon layui-icon-screen-full" aria-hidden="true"></i></button>');
			$expand.on('click',function(){
				var label = $.trim($dom.prev('.layui-form-label').text());
				openExpandedEditor(cm,label,$expand);
			});
			$dom.append($expand);
		}
		codeMirrorInstances[$(this).attr('codemirror')] = cm;
		cm.on('focus',function(){ editorTools.focus(cm); });
		cm.on('change',function(){
			$dom.attr('data-value',cm.getValue());
			if($dom.attr('codemirror') == 'condition'){
				var $select = $('select[name="exception-flow"]');
				$select.siblings("div.layui-form-select").find('dl dd[lay-value=' + $select.val() + ']').click();
			}
			serializeForm();
		});
		codeMirrorInstances[$(this).attr('codemirror')] = cm;
	});
}
function openExpandedEditor(editor,label,$expand){
	var source = editor.getDoc();
	var linked = source.linkedDoc({sharedHist:true});
	var viewport = document.documentElement;
	$expand.prop('disabled',true);
	layui.layer.open({
		type : 1,
		title : label ? '放大编辑 · ' + $('<span>').text(label).html() : '放大编辑',
		content : '<div class="expanded-code-editor"></div>',
		skin : 'codemirror',
		// CodeMirror 按实际像素定位光标，弹窗打开时保持坐标比例稳定
		anim : -1,
		area : [Math.min(800,viewport.clientWidth - 24) + 'px', Math.min(440,viewport.clientHeight - 24) + 'px'],
		success : function(dom){
			// 共享文档内容与撤销历史，原字段继续参与流程表单保存
			var expanded = CodeMirror(dom.find('.expanded-code-editor')[0],{
				value : linked,
				mode : editor.getOption('mode'),
				theme : editor.getOption('theme'),
				placeholder : editor.getOption('placeholder')
			});
			initHint(expanded);
			expanded.setSelections(source.listSelections());
			expanded.focus();
		},
		end : function(){
			source.unlinkDoc(linked);
			$expand.prop('disabled',false);
		}
	});
}
function loadDataSources($datasource){
	// 在异步加载期间保留已选项，切换节点时表单仍能序列化原数据源
	var selected = $datasource.attr('data-selected');
	if(selected){
		$datasource.empty().append(new Option('正在加载数据源',selected,true,true));
	}
	$.ajax({
		url : 'datasource/all',
		success : function(datasources){
			if(!$datasource[0] || !document.body.contains($datasource[0])){ return; }
			$datasource.empty();
			for(var i =0;i<datasources.length;i++){
				var ds = datasources[i];
				$datasource.append(new Option(ds.name,ds.id));
			}
			if(selected && $datasource.val(selected).val() == null){
				$datasource.append(new Option('数据源不可用 · ' + selected,selected,true,true));
			}
			layui.form.render('select');
		}
	});
}
function getCellData(cellId,keys){
	var cell = editor.getModel().getCell(cellId);
	var data = [];
	var object = cell.data.object;
	for(var k in keys){
		var key = keys[k];
		if(Array.isArray(object[key])){
			var array = object[key];
			for(var i =0,len = array.length;i<len;i++){
				data[i] = data[i] || {};
				data[i][key] = array[i];
			}
		}
	}
	return data;
}
function serializeForm(){
	var $container = $(".properties-container");
	var _version = $container.data('version');
	if(_version && _version != version){
		return;
	}
	var cellId = $container.attr('data-cellid');
	var model = editor.getModel();
	var cell = model.getCell(cellId);
	if(!cell){
		return;
	}
	var shape = cell.data.get('shape');
	cell.data.reset({});
	$.each($(".properties-container form").serializeArray(),function(index,item){
		var name = item.name;
		var value = item.value;
		if($(".properties-container form *[name="+name+"].array").length > 0){
			var array = cell.data.get(name) || [];
			array.push(value);
			cell.data.set(name,array);
		}else{
			if(name == 'value'){
				if(cell.getValue() != value){
					model.beginUpdate();
					try{
						cell.setValue(value);
						model.execute(new mxValueChange(model,cell,value));
					}finally{
						model.endUpdate();
					}
				}
			}
			if(name == 'lineWidth'){
				editor.graph.setCellStyles('strokeWidth',value,[cell]);
			}
			if(name == 'line-style'){
				editor.graph.setCellStyles('sharp',undefined,[cell]);
				editor.graph.setCellStyles('rounded',undefined,[cell]);
				editor.graph.setCellStyles('curved',undefined,[cell]);
				editor.graph.setCellStyles(value,1,[cell]);
			}
			cell.data.set(name,value);
		}
	});
	$(".properties-container form [codemirror]").each(function(){
		var $dom = $(this);
		var name = $dom.attr('codemirror');
		var value = $dom.attr('data-value');
		if($dom.hasClass("array")){
			var array = cell.data.get(name) || [];
			array.push(value);
			cell.data.set(name,array);
		}else{
			cell.data.set(name,value);
		}
	});
	$(".properties-container form input[type=checkbox]").each(function(){
		if(this.value == 'transmit-variable'){
			if($(this).is(":checked")){
				editor.graph.setCellStyles('dashed',undefined,[cell]);
			}else{
				editor.graph.setCellStyles('dashed',1,[cell]);
			}
		}
		cell.data.set(this.value,$(this).is(":checked") ? '1': '0');
	});
	cell.data.set('shape',shape);
}
function appendConfigRow(template, target, values){
	var fragment = document.getElementById(template).content.cloneNode(true);
	fragment.querySelectorAll('[name]').forEach(function(input){
		if(values && values[input.name] !== undefined){
			input.value = values[input.name];
		}
	});
	document.getElementById(target).appendChild(fragment);
}
function loadExtractRules(cell){
	var fields = Array.from(document.getElementById('extract-row').content.querySelectorAll('[name]'),function(field){
		return field.name;
	});
	var data = cell.data.object;
	// 兼容早期模板把默认表达式原样保存到流程的情况
	if(data.source && data.source !== "{{=d.data.object.source || '${resp}'}}"){
		$('.extract-panel input[name=source]').val(data.source);
	}
	var rows = data.extractMode == 'multi' ? getCellData(cell.id,fields) : [data];
	rows.forEach(function(row){
		if(data.extractMode != 'multi'){
			row = $.extend({},row,{resultName: row.resultName || 'items'});
		}
		appendConfigRow('extract-row','extract-rules',row);
	});
}
function addFailurePolicy(cell){
	var options = {inherit:'使用全局配置',flow:'按连线处理',fail:'终止任务',pause:'暂停，等待人工处理',retryPause:'自动重试后暂停',skip:'跳过当前记录'};
	var $select = $('<select name="failurePolicy" lay-filter="nodeOption">');
	Object.keys(options).forEach(function(key){
		$select.append(new Option(options[key],key));
	});
	$select.val(cell.data.get('failurePolicy') || 'inherit');
	var $row = $('<div class="layui-form-item"><label class="layui-form-label">节点异常</label><div class="layui-input-block"></div></div>');
	$row.find('.layui-input-block').append($select);
	$('.properties-container form').first().append($row);
}
function refreshNodeOptions(){
	var $panel = $('.properties-container');
	$panel.find('[data-visible]').each(function(){
		var $scope = $(this).closest('.extract-rule');
		if(!$scope.length){ $scope = $panel; }
		var visible = this.dataset.visible.split(' ').every(function(test){
			var parts = test.split(':');
			return parts[1].split(',').indexOf($scope.find('[name="' + parts[0] + '"]').val()) >= 0;
		});
		$(this).toggle(visible);
	});
	var examples = {css: '.list a', xpath: '//article/a', json: '$.data.items', regex: 'id=(\\d+)'};
	$panel.find('.extract-rule').each(function(){
		$(this).find('[name=rule]').attr('placeholder',examples[$(this).find('[name=method]').val()]);
	});
}
function validateExtract(data){
	if(data.extractMode != 'multi'){
		return (data.rule || '').trim() ? '' : '请填写提取规则';
	}
	if(!data.rule || !data.rule.length){ return '请至少添加一条提取规则'; }
	var names = new Set();
	for(var i = 0; i < data.rule.length; i++){
		var name = data.resultName[i].trim();
		var prefix = '第 ' + (i + 1) + ' 条规则';
		if(!name || !data.rule[i].trim()){ return prefix + '需要填写输出变量和提取规则'; }
		if(names.has(name)){ return prefix + '的输出变量重复'; }
		names.add(name);
	}
	return '';
}
function previewExtract(button){
	var $panel = $(button).closest('.extract-panel');
	var $row = $(button).closest('.extract-rule');
	var $sample = $panel.find('.extract-sample').prop('open',true);
	var $result = $sample.find('.extract-result');
	var sample = $sample.find('textarea').val();
	if(!sample.trim()){
		$sample.find('textarea').focus();
		$result.text('请先粘贴样例内容，再点击试跑');
		return;
	}
	// 只提交选中的行，允许其他规则尚未填写完成
	var config = {extractMode:'multi'};
	($row.length ? $row : $panel).find('.array').each(function(){
		(config[this.name] || (config[this.name] = [])).push(this.value);
	});
	var error = validateExtract(config);
	if(error){ $result.text(error); return; }
	$panel.find('.extract-preview').prop('disabled',true);
	$result.text('正在试跑…');
	$.ajax({
		url: 'spider/extract/preview',
		type: 'POST',
		dataType: 'json',
		data: {configuration: JSON.stringify(config), sample: sample},
		success: function(response){
			$result.text(response.code == 1 ? JSON.stringify(response.data,null,2) : response.message || '试跑失败');
		},
		error: function(){ $result.text('试跑请求失败，请检查服务连接和样例大小'); },
		complete: function(){
			$panel.find('.extract-preview').prop('disabled',false);
			$result[0].scrollIntoView({block:'nearest'});
		}
	});
}
function populateBranchEdge(cell){
	var routes = new Set((cell.source.data.get('route') || []).map(function(name){ return name.trim(); }));
	var current = (cell.value || '').trim();
	var $input = $('.properties-container input[name=value]');
	var $select = $('<select name="value" lay-filter="nodeOption">').append(new Option('默认分支',''));
	if(current && !routes.has(current)){
		$select.append(new Option('未配置的分支 · ' + current,current));
	}
	routes.forEach(function(route){
		if(route){ $select.append(new Option(route,route)); }
	});
	$input.closest('.layui-form-item').find('label').text('匹配分支');
	$input.replaceWith($select.val(current));
}
function populatePageNodes(cell){
	var $select = $('.properties-container select[name=checkNode]');
	var selected = cell.data.get('checkNode');
	var seen = new Set([cell]);
	// 仅列出页内可到达的节点，过滤分页完成后的路径和嵌套执行范围
	function visit(node){
		(node.edges || []).forEach(function(edge){
			var target = edge.target;
			if(edge.source !== node || !target || seen.has(target)){ return; }
			if(node.data.get('shape') == 'pagination'){
				var after = edge.data && edge.data.get('pagination-phase') == 'after';
				if((node === cell) == after){ return; }
			}
			seen.add(target);
			$select.append(new Option(target.value + ' (#' + target.id + ')', target.id));
			if(target.data.get('loopMode') != 'serial'){ visit(target); }
		});
	}
	visit(cell);
	if(selected){
		$select.val(selected);
		if(!$select.val()){
			$select.append(new Option('请重新选择判定位置 (#' + selected + ')',selected,true,true));
		}
	}
}
function resizeSlideBar(){
	$('.editor-container,.xml-container').css('left',$('.sidebar-container').outerWidth() + 'px');
}

function validXML(callback){
	serializeForm();
	var cell = editor.valid();
	if(cell){
		layui.layer.confirm("检测到有箭头未连接到节点上，是否处理？",{
			title : '异常处理',
			btn : ['处理','忽略'],
		},function(index){
			layui.layer.close(index);
			editor.selectCell(cell);
		},function(){
			callback&&callback();
		})
	}else{
		callback&&callback();
	}
}
$(function(){
	$.ajax({
		url : 'spider/other',
		type : 'post',
		data : {
			id : getQueryString('id')
		},
		dataType : 'json',
		success : function(others){
			flows = others;
		}
	})
	$.ctrl = function(key, callback, args) {
	    var isCtrl = false;
	    $(document).keydown(function(e) {
	        if(!args) args=[];
	        if(e.keyCode == 17) isCtrl = true;
	        if(e.keyCode == key.charCodeAt(0) && isCtrl) {
	            callback.apply(this, args);
	            isCtrl = false;
	            return false;
	        }
	    }).keyup(function(e) {
	        if(e.keyCode == 17) isCtrl = false;
	    });        
	};
	$.ctrl('S', function() {
		$('input,textarea').blur();
		Save();
	});
	$.ctrl('Q', function() {
		$('input,textarea').blur();
		$(".btn-test").click();
	});
	resizeSlideBar();
	var templateCache = {};
	function loadTemplate(cell,model,callback){
		serializeForm();
		var cells = model.cells;
		var template = cell.data.get('shape') || 'root';
		if(cell.isEdge()){
			template = 'edge';
		}
		var v = version;
		var render = function(){
			layui.laytpl(templateCache[template]).render({
				data : cell.data,
				value : cell.value,
				flows : flows || [],
				model : model,
				cell : cell
			},function(html){
				$(".properties-container").attr('data-version',v).html(html).attr('data-cellid',cell.id);
				if(template == 'extract'){
					loadExtractRules(cell);
				}else if(template == 'transform'){
					var source = cell.data.get('source');
					if(source && source !== "{{=d.data.object.source || '${rows}'}}"){
						$('#transform-form [codemirror=source]').attr('data-value',source);
					}
					var fieldKeys = ['field-source', 'field-target', 'field-type', 'field-default', 'field-required'];
					getCellData(cell.id, fieldKeys).forEach(function(row){
						appendConfigRow('transform-field-row','transform-fields',row);
					});
				}else if(template == 'branch'){
					var rules = getCellData(cell.id,['route','left','operator','right']);
					(rules.length ? rules : [{}]).forEach(function(row){
						appendConfigRow('branch-row','branch-rules',row);
					});
				}else if(template == 'pagination'){
					populatePageNodes(cell);
				}else if(template == 'edge' && cell.source && cell.source.data && cell.source.data.get('shape') == 'branch'){
					populateBranchEdge(cell);
				}
				if(['request','output','executeSql','extract','transform','variable','function','branch'].indexOf(template) >= 0){
					addFailurePolicy(cell);
				}
				refreshNodeOptions();
				layui.form.render();
				renderCodeMirror();
				resizeSlideBar();
				callback&&callback();
			})
		}
		if(templateCache[template]){
			render();
			return;
		}
		$.ajax({
			url : 'resources/templates/' + template +".html",
			async :false,
			success : function(content){
				templateCache[template] = content;
				render();
			}
		});
	}
	if (!mxClient.isBrowserSupported()){
		layui.layer.msg('浏览器不支持!!');
	}else{
		editor = new SpiderEditor({
			element : $('.editor-container')[0],
			selectedCellListener : function(cell){	//选中节点后打开属性面板
				loadTemplate(cell,editor.getModel(),serializeForm);
			}
		});
		//绑定工具条点击事件
		bindToolbarClickAction(editor);
		//加载图形
		loadShapes(editor,$('.sidebar-container')[0]);
		layui.form.on('checkbox',function(e){
			serializeForm();
		});
		layui.table.on('tool',function(obj){
			layui.layer.confirm('您确定要删除吗？',{
				title : '删除'
			},function(index) {
				obj.del();
				serializeForm();
				renderCodeMirror();
				layui.layer.close(index);
			});
		})
		//节点名称输入框事件
		$("body").on("mousewheel",".layui-tab .layui-tab-title",function(e,delta){
			var $dom = $(this);
			var wheel = e.originalEvent.wheelDelta || -e.originalEvent.detail;
		    var delta = Math.max(-1, Math.min(1, wheel) );
		    e.preventDefault = function(){}
		    if(delta > 0){
		        $dom.scrollLeft($dom.scrollLeft()-60);
			}else{
				$dom.scrollLeft($dom.scrollLeft()+60);
			}
			return false;
		}).on("blur","input,textarea",function(){
			serializeForm();
		}).on("click",".history-version li",function(){
			var timestamp = $(this).data("timestamp");
			layui.layer.confirm('你确定要恢复到该版本吗？',function(index){
				layui.layer.close(index);
				var layerIndex = layui.layer.load(1);
				$.ajax({
					url : 'spider/history',
					data : {
						id : id,
						timestamp : timestamp
					},
					success : function(data){
						if(data.code == 1){
							version = timestamp;
							editor.setXML(data.data);
							layui.layer.close(layerIndex);
							layui.layer.msg('恢复成功')
						}else{
							layui.layer.msg(data.message);
						}
					}
				})
			});
		}).on("click",".btn-history",function(){
			$.ajax({
				url : 'spider/history',
				data : {
					id : id
				},
				success : function(data){
					if(data.code == 1){
						if(data.data.length > 0){
							var array = [];
							for(var i = data.data.length - 1;i >=0;i--){
								var timestamp = Number(data.data[i])
								array.push({
									time : new Date(timestamp).format('yyyy-MM-dd hh:mm:ss'),
									timestamp : timestamp
								})
							}
							layui.laytpl($('#history-version-tmpl').html()).render(array,function(html){
								layui.layer.open({
									type : 1,
									title : '历史版本',
									id : 'history-revert',
									shade : 0,
									resize : false,
									content : html,
									offset : 'rt'
								})
							})
						}else{
							layui.layer.msg('暂无历史版本！');
						}
					}else{
						layui.layer.msg(data.message);
					}
				}
			})
		}).on("click",".table-row-add",function(){	//添加一行
			serializeForm();
			var tableId = $(this).attr('for');
			var $table = $('#' + tableId);
			var cellId = $table.data('cell');
			var data = getCellData(cellId,$table.data('keys').split(","));
			data.push({});
			layui.table.reload(tableId,{
				data : data
			});
			renderCodeMirror();
		}).on("click",".table-row-up",function(){	//上移
			var current = $(this).parent().parent().parent(); //获取当前<tr>
			var prev = current.prev();  //获取当前<tr>前一个元素
			if (current.index() > 0) {
				current.insertBefore(prev); //插入到当前<tr>前一个元素前
				serializeForm();
			}
			renderCodeMirror();
		}).on("click",".table-row-down",function(){	//下移
			var current = $(this).parent().parent().parent(); //获取当前<tr>
			var next = current.next(); //获取当前<tr>后面一个元素
			if (next) {
				current.insertAfter(next);  //插入到当前<tr>后面一个元素后面
				serializeForm();
			}
			renderCodeMirror();
		}).on("click",".editor-form-node .function-remove,.editor-form-node .cmd-remove",function () {
			var $dom = $(this).parents(".draggable");
			$dom.remove();
			serializeForm();
		}).on("click",".editor-form-node .cookie-batch",function(){
			var tableId = $(this).attr('for');
			var $table = $('#' + tableId);
			var cellId = $table.data('cell');
			var data = getCellData(cellId,$table.data('keys').split(","));
			layui.layer.open({
				type : 1,
				title : '请输入Cookie',
				content : `<textarea id="cookies" name="cookies" placeholder="请输入Cookies，分号( ; )分隔Cookie，等于号( = )分隔name和value" autocomplete="off" class="layui-textarea"  lay-verify="required" style="height:250px"></textarea>`,
				area : '800px',
				btn : ['关闭','设置'],
				btn2 : function(){
					var cookieStr = $("#cookies").val();
					var cookieArr = cookieStr.split(";");
					var length = $(".draggable").length;
					serializeForm();
					for (var i = 0; i < cookieArr.length; i++) {
						var cookieItem = cookieArr[i];
						var index = cookieItem.indexOf("=");
						if (index < 0) {
							layer.alert('cookie数据格式错误');
							appendFlag = false;
							return;
						} else {
							data.push({
								'cookie-name' : $.trim(cookieItem.substring(0, index)),
								'cookie-value' : $.trim(cookieItem.substring(index + 1))
							})
						}
					}
					layui.table.reload(tableId,{
						data : data
					});
					renderCodeMirror();
					serializeForm();
				}
			})
		}).on("click",".editor-form-node .header-batch",function(){
			var tableId = $(this).attr('for');
			var $table = $('#' + tableId);
			var cellId = $table.data('cell');
			var data = getCellData(cellId,$table.data('keys').split(","));
			layui.layer.open({
				type : 1,
				title : '请输入Header',
				content : `<textarea id="headers" name="headers" placeholder="请输入Headers，一行一个，冒号( : )分割name和value" autocomplete="off" class="layui-textarea"  lay-verify="required" style="height:250px"></textarea>`,
				area : '800px',
				btn : ['关闭','设置'],
				btn2 : function(){
					var headerStr = $("#headers").val();
					var headerArr = headerStr.split("\n");
					var length = $(".draggable").length;
					for (var i = 0; i < headerArr.length; i++) {
						var headerItem = headerArr[i];
						var index = headerItem.indexOf(":");
						if (index < 0) {
							layer.alert('header数据格式错误');
							return;
						} else {
							data.push({
								'header-name' : $.trim(headerItem.substring(0, index)),
								'header-value' : $.trim(headerItem.substring(index + 1))
							})
						}
					}
					layui.table.reload(tableId,{
						data : data
					});
					renderCodeMirror();
					serializeForm();
				}
			})
		}).on("click",".editor-form-node .parameter-batch",function () {
			var tableId = $(this).attr('for');
			var $table = $('#' + tableId);
			var cellId = $table.data('cell');
			var data = getCellData(cellId,$table.data('keys').split(","));
			layui.layer.open({
				type : 1,
				title : '请输入参数',
				content : `<textarea id="paramters" name="paramters" placeholder="请输入参数，一行一个，冒号( : )、等号（ = ）、空格（  ）或tab（ \t ）分割name和value" autocomplete="off" class="layui-textarea"  lay-verify="required" style="height:250px"></textarea>`,
				area : '800px',
				btn : ['关闭','设置'],
				btn2 : function(){
					var paramterStr = $("#paramters").val();
					var paramterArr = paramterStr.split("\n");
					var length = $(".draggable").length;
					for (var i = 0; i < paramterArr.length; i++) {
						var paramterItem = paramterArr[i];
						var index = -1;
						var indexArr = [];
						indexArr.push(paramterItem.indexOf(":"));
						indexArr.push(paramterItem.indexOf("="));
						indexArr.push(paramterItem.indexOf(" "));
						indexArr.push(paramterItem.indexOf("\t"));
						for (var j = 0; j < indexArr.length; j++) {
							if (indexArr[j] >= 0) {
								if (index < 0) {
									index = indexArr[j];
								}
								index = Math.min(index, indexArr[j]);
							}
						}
						if (index < 0) {
							layer.alert('参数数据格式错误');
							return;
						} else {
							data.push({
								'parameter-name' : $.trim(paramterItem.substring(0, index)),
								'parameter-value' : $.trim(paramterItem.substring(index + 1))
							})
						}
					}
					layui.table.reload(tableId,{
						data : data
					});
					renderCodeMirror();
					serializeForm();
				}
			})
		}).on("click",".editor-form-node .function-add",function(){
			var $button = $(this);
			var example = $button.attr('data-example');
			var index = $button.closest('form').find('.draggable').length;
			while(document.getElementById('function' + index)){
				index++;
			}
			var $row = $('<div id="function' + index + '" class="draggable" draggable="true" ondragstart="drag(event)" ondrop="drop(event)" ondragover="allowDrop(event)">'
				+ '<div class="layui-form-item function-row"><div class="function-row-label">'
				+ '<button type="button" class="layui-icon layui-icon-close function-remove" title="删除函数" aria-label="删除函数"></button>'
				+ '<span>执行函数</span></div>'
				+ '<div class="layui-input-block array" codemirror="function" placeholder="填写 ${函数名(参数)}"></div>'
				+ '</div></div>');
			$row.find('[codemirror]').attr('data-value',example || '');
			$button.closest('.layui-form-item').before($row);
			renderCodeMirror();
			if(example){
				serializeForm();
			}
			$row.find('.CodeMirror')[0].CodeMirror.focus();
		}).on("click",".editor-form-node .cmd-add",function(){
			var index = $(".draggable").length;
			$(this).parent().parent().before('<div id="' + index + '" class="draggable" draggable="true" ondragstart="drag(event)" ondrop="drop(event)" ondragover="allowDrop(event)"><div class="layui-form-item layui-form-relative"><i class="layui-icon layui-icon-close cmd-remove"></i><label class="layui-form-label">执行命令</label><div class="layui-input-block array" codemirror="cmd" placeholder="执行命令"></div></div></div>');
			renderCodeMirror();
		});
		layui.form.on('select(bodyType)',function(e){
			var bodyType = $(e.elem).val();
			$(".form-body-raw,.form-body-form-data").hide();
			if(bodyType == 'raw'){
				$(".form-body-raw").show();
			}
			if(bodyType == 'form-data'){
				$(".form-body-form-data").show();
			}
			renderCodeMirror();
			serializeForm();
		});
        layui.form.on('select(targetCheck)', function (data) {
            var targetDiv = $(data.elem).attr('target-div');
            var targetValue = $(data.elem).attr('target-value');
            if (targetDiv != null) {
                if (data.elem.value == targetValue) {
                    $("." + targetDiv).show();
                } else {
                    $("." + targetDiv).hide();
                }
            }
        });

		layui.form.on('checkbox(targetCheck)', function (data) {
			var targetDiv = $(data.elem).attr('target-div');
			if (targetDiv != null) {
				if (data.elem.checked) {
					$("." + targetDiv).show();
				} else {
					$("." + targetDiv).hide();
				}
			}
		});
		layui.element.on('tab',function(){
			for(var key in codeMirrorInstances){
				codeMirrorInstances[key].refresh();
			}
		})
		layui.form.on('select',serializeForm);
		layui.form.on('select(nodeOption)',function(){
			refreshNodeOptions();
			serializeForm();
		});
		var id = getQueryString('id');
		if(id != null){
			$.ajax({
				url : 'spider/xml',
				async : false,
				data : {
					id : id
				},
				success : function(xml){
					editor.setXML(xml);
				}
			})
			//editor.importFromUrl('spider/xml?id=' +  id);
		}
		editor.onSelectedCell();
	}
	/**
	 * 加载各种图形
	 */
	function loadShapes(editor,container){
		//定义图形
		var shapes = [{
			name : 'start',
			title : '开始',
			image : 'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAACAAAAAgCAYAAABzenr0AAABwUlEQVRYR9WXz1XCQBDGv9GD3sSDkpvYAR2IHWAF0oFsBUIFGyoQK1ArECpQK8BjcsMbnj7fRsN7hPDcCRt87nl25jez828FinNq2d0TWAINAR4XhJkbmStUrImK7+WGZeNAMBOgkd8hMUqN9H11lMl5A/x4/1BUsiCOt4mCN0BkOYDgds0L4jIxMqkahX8EEHMGoFX0NOmLtxOVcyCy7EDwXFRA4iM1skzKKs/gRd+M+SJAuwTgKTXSrWI4v/MrQBTzDkCvzAgJkxqJawOILHsQOIDyQ5wnRt5rAWiOeCPEZu+I+8RIaWQ0QGtP4DreocBuCvtSeQDvna4VgGjEaxCDsnLTeOUpO3azJAM4sWzvf3vd8bwcRowYZgBRTFfjuzXuDBNTiSxbELgut/vjIrCpy9VNk4/y0ABZYmnGc2gA966q/lAHwDQx4p3QwQG0a1owADeaAYw/gcFf5cBkQVxpjGetOGQZklDvB6EB1BtSaAD1PyEIAIk3AeLEyFjbQYMAAKiUgHkSBhlG2vpfWUojywkEF9rwrcgTqg5YBGgReBXBUWUIYpgYcduU6ixXsmwXRLaEuk/Ima+WbRLQ2fgC+RzXgT1bPk8AAAAASUVORK5CYII=',
			hidden : true,
			defaultAdd : true
		},{
			name : 'request',
			image : 'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAACAAAAAgCAYAAABzenr0AAACbUlEQVRYR+2XTXLTQBCFX5sF7DALsHaYE+AbxD4ByQlITmDrBCQnGHMClBMkOUHMCRAnIOwU2JhdssCPamnkkmRJM5KTKqpgqryxpqe/7unpH0HHFRhOIXhPYCLARMUJxALEIM6TUFZdjhTfzS8NJ08EBsDUIbP6TYQ/Q4l9zvYCUKspuBBg6HMogbUQRz7ecAKo5QPBta/yHFAhNsTM5QknQLDkNwBjH8tr9twkC3nTJtsKEBgeQ/Cpp/JMjDhJQomazmgFGBleiuDdPgAkrm5DOewFECzJfZTnsslCGg1NPwSGYwqMCOJkLme54GMAvDI8HAjmG+Ljj1AuUwD754VVHCULORkaDp/ZRLOvF+6AeB3KuhRTWdI63rqmct8RBmgMnD5AJCZCLNO4JL7eA1OF2gKoxU+BlQje9lHgK1NUrjKl4OgMQcxsLVj6gFeV7wDYgDyF4IOPRXl0B4YrCA6cMsRZEsppcd/O8wgM/wP8Yx4YGWqiLOZ7rXxe1a9zEAI3yH5ZnSKuZJ902wNg56FImobLKVd7PveTAtAZgPgMYNszbrJesrz+hmeoHrh2JpUeHtgQR1oBXYno0QBAzKqNam2jMDJci+C5ywtdY+COeKEVsNUD+nFkqMVl/pAATa1ZrQfsEPLlIQHq7r+2GqYlOZsD0rGrbXW5Ah3f7olZ6xVUlWv9bqvzXgDEdwhe275hB6LcERUtt/18YBjpMFrnCSeA7fuKvWDVE1uAkqLKMJEeAGiVTC3JVxMAiV8CLIoDSV1DWooBLUqqpCpYVGjTtg4ZY03XJYBsTF8TiKrJJj8jhyAR3oaSNqh/AKendd/nwfiIAAAAAElFTkSuQmCC',
			title : '开始抓取',
			desc : '抓取静态HTML页面或者API接口，响应默认保存到 resp，结果摘要默认保存到 requestResult。<br/>支持方法参考命令提示。'
		},{
			name : 'variable',
			image : 'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAACMAAAAgCAYAAACYTcH3AAACe0lEQVRYR+2WMW5TQRCGv0mEoMMUKK80J0joKJBITgCUVAkniLehjQ+A9GwugLlBboA5QZITYLpnaEwXkZhBs+xu1s8vkhMDMpItudh9szP//PPP7Aor9JMVwsLqgmmV2roD7W9OTpsYe1jqzgWMJk4m9e/FO30W986nnDXZ1P2bPzsT480ws9XTE4EdlNeVk0EesCj1AOE9MKw6smffzPk9oQQOGsAPz5WXOajcP4KB9+cUTrng6SyYUici3M8DxiDRkSpnYyc+o+TcHCpnAhOFlgjb4VwCbuuipxr2R0A7T0DhSR1MT4RDb6Q8qpzYIYpS2wif/bbixk56Ram7CB+D7QyTRanDkDlVR1KMDIz5/wAMfhp4aJvPGTBNQT0DpSaQ58oDo95KdBeslKOxk06eZW6Pslc5GdaYIfrJz811U8zK6jjuyOPgxFhpWzaVkxl9eN1sso2ya3+FHYFWCtIERvlUOdmt66wJTBSqL5UHcVWOlKUH2dcjVToxuCrfTW9+/Vug5mOemUXBhLJ4IavSD473Ub5UTpLosu7y9Z9CL7ZoUWoX4ehPgYkaGfnugFYUbuquUo9FeG7rXKQhmfRtaWZyIadBFoQb10WpA4T9vJu8fjY4ROlmmkmdlrrpJmUK7Zzas0m4Nj03hZO6CEP797MRkUSfgZlrBDt37d1kwTZgYIPMJmWcOXnwYNP1UxtsJtm/a7amKYWOQverk+OQoDF2MIUXTVfO6l6UTZT/y701M9exvWZmzcxNO3F1NbPV18OZt8hNU1vCXn/w9upJmD0tl/B566MqvKo/O+3umHuB3TrC4gdHesmb1dXM4on8Hcs1M//FBP4FX81QGwO29kEAAAAASUVORK5CYII=',
			title : '定义变量',
			desc : '定义流程变量。<br/>定义变量有先后顺序，先定义变量后续可以使用，拖动可以交换变量顺序。'
		},{
			name : 'loop',
			image : 'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAACAAAAAgCAYAAABzenr0AAADO0lEQVRYR9WWS2hTURCGvwnVlVjpzgdWxQeo0IWP7rQuRBQVFayLSlUQH5V2UWhzo4takOTGCF1UlOJCKyJiFxUFSwWxioguRBEV31qhVXeKSI3ajJybGxPTJDdpCtUDIeFmZv7vzpmZc4RxXjLO+vzHAH4tZZhySihzsih8JCTPCs1o/hlo0UlE2QlsA2YD0zOI3QV68dFBUD7kA+MN0KIT+U4zwg5gbkrQn8ArYELac2MyCJzClsNeELkB/DoT4SJQ6QZ6AZzFRw8TeEyr/HCeH9YyhqhEWAzUAbNc+26GaSIir7OBZAcIaCXKbaAEGAIaidJJm5jf2ZelRrwFnO0y6wlCNSF5mskpM0CdTmIyX12HAWLs4Khc90rnX/9bagBO/4FQ1hGW9+kxMgNYesEpNuUtw2zimDwqSDxhbOlupxbMUjoIyz5vAEuN0UnXqYawnB+VeBKiCTjqxjNZ6EmNNzIDlt4AqhDaCUlDUeJJiHNATaaYIwECuhClOp8WyhsuoOtRrjhta8u83BnIO2qBhpaq67EUW+4nvP/OgKWm55cBzdjSVaBEZnOzpcoUBDMlTX3tdVs0ii2rkgBx8a0pUcw2FA9h6QAwzZkHsCjlexBbpscBRoonOIqHCOhGlLNAacrLfUGoJSSXBUurAFP55kTrRylH+YwwBegzaSp6K/y6AnGG0hzgDcouwnIrLmmWXyP4uIk6J912FNP7gwjfxqwbDupiYrTjo56gPM5WhHuADicDMZYTkZdFv71HgPQuMMdtXFRpICztYwJgqSnuOpRDhOWO1yS8CqwFerBlXdEAAZ2PYg6yGUBr+paOnIR+rUXodIXbsKWxKIhkhw3gYwlB+eQ9Cf16HOGAa1iPLcdHBWHpEeCQ67sGW66lx8l+IUmdDUITITlWEERAT6Dsd326sWVLJv/cV7Lk/Da+ffiwCUpvTpD4wWO6aYNr14Ut1dl8vC+lliaKMh5DuYQP08cP8HEP5RcxKlAWIKxOETbWFraEcwF7Azhh1LyR+Szx3AYzQ+AMMTqJyEMv+/wAElEs3QxUACvdA2YqEAWeu/Oj3xG35Z2XcOZJmK/XGNoVloExFP5nMvAbItf8IXnK1DcAAAAASUVORK5CYII=',
			title : '循环',
			desc : ''
		},{
			name : 'forkJoin',
			image : 'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAACAAAAAgCAYAAABzenr0AAADWElEQVRYR8WX34sVZRjHP9+tqJtA+uHMuY2gOwkSgugfCLopSLMNE6tNVDwzq6hYrLvBlhvovCNsucUWhiYaeBV40z8Q1E13UXQVnjlh3XQZ7TdGz7F1d+bMnEPie3ne93m+n3eeX+8R93jpHuszMcDjmZ++Tzwn85f+4dr1I7oxyWUmAoiCdwLnBGvAA8B11pgrZnVlXIixATqZpy0uYBaKVPNbMm95SJwDdlpM97v6ahyIsQDi4N3A+aH4eqEo9wWZaeCNItGXbSFaA0RnvVdrrFaJD8Xi4PPAbps3+6k+bwPRCqCTe8ZmZZT4bYjMq4i9Eu/0uvq0CaIRIA7eDyy3ER+KRZlXJGaAA0Wij0dBjASIgg8J8nHE14VjGdhv6PYTna2DqAXoZJ61OD2J+FCsE5wbDkkc7nV1pgqiEiDOfRSzVCceZU40xS7Mkzedil+8xqV+qrBRJM5dXmIWcazo6qON+5sAOsEnDIt14nHmecTJcl/wY+nQsG34W9kbNkFkXkIcFbzbS/TB+v07AOLgOWChVjz4FeBKkaj6ywUb2FEk+nojRBS8KDgBnCwSvT/cv+2ok/sZm+8b6rzc/6bqlqXDwdd5sUi0vSrecfACMCexvdfVD7eiN1hR5rJ2TxWJttZlbBz8p82BfqpLVWeizLsklotEj1TtP7bkh+9/kN+Bw8PyHBfgD5m3e6muVgl0Mr9s8VmR6NHaS2T+GZFtAmgVgtzfsca1kSGY4oWiq2crQ3DGO5jicmUIbsawKQkHFTAqCW3SynL8b5DNF6nKXBhU8AbUpjKMgq8KXiqT1fDTIJGeGlWGw1ki814v1WJtGd5uow2NKM68B3EQeGJg8yuwVFl+ubsyZYM6XiRaamxEwwP/RyuOg48Bp4AjRaLTVXlx94bRIF8skn5XeV1V3JVx3An+0HAcc7BIVU7F2tUIUFp2Ms9Y7R4kUXAmSAT7eolWRonf0QmbDg46ZdOT7BNgn+GtfqLVJp9jAQz6RO2jNA7+AiirY0/RVfk2bLVahWC9pyj3azIX1w+tOLicDa/KvN5LdbGVcl0jamMc32qp5TPrt0E769jM9hNdbmPf2IjaONkavG0Kni//mv0N395I1Wtj17oRTeJsEpuxc2ASkVE2/wK1YaYwksZPTgAAAABJRU5ErkJggg==',
			title : '执行结束',
			desc : ''
		},{
			name : 'comment',
			image : 'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAACAAAAAgCAYAAABzenr0AAAD/0lEQVRYR82WT2hcdRDHP9+XGL1YpaTZtzGEotX0UISSih78Uy8t2ksrVPBkVVBKafZtbNOjFUGIjdm3W0xVCjagXrSVglT0orQHlVrQIIoYK2hNXkwo0XowJdmR93Y3vt0k+3aDVn+w8Njf/GY+v5n5zYz4j5eate/6thu4C1gHdBjMCS4a/OSInx1x/pc+XWpUb0MA6bz1mvEkEBoPDddbM4gTBqNTGX2dBFIXIJW3TRTZL/H0MoquAt8jihTpQbTVyMwjjgUZ9dWDWBHAzdlWHN7C6IwUGOOI44Jxc/g26NM3ccWdvvUsQI+MjYh+IFXev6gieyb7dW45kGUB3JwdRjy3eMA4utDGi9P7FCS5NNyPYERBxraYjueDrA7Xnl8CkB62+8zhbOzgw0FWHzRiuFbGzdkAYjCm68Egq0/icksAXN9+AG4NhQJPDSVpEpzrm0UyYsJgezw5qwy4eStg7C/H/FCQ1UsrKe8csvZiC58i5lqL3H+pX5dXknVz9hDiTJRKxutTWT1TkV0E6Mrb7fMwhnGDiY+mMtpe72ZVeWIsG9/4eTdnBVS6nMSWyYwulJxSXjGFUw48MOHpuyTXpvL2powrgae9SbLrXjG35SrnEBuAkcDTvkWADQW7/g+Lbn8HcCDw9HKSwtXsuzk7gDgCTAeeOhYB3JztQLxfjv2STF3O2NqCrWkrcjrc+9PYNZvVbBJUeti2mcOHZblHA0/vRCFwc7YXMRJ+z8+xZuaQriQpiwqV+HgV0L+VdR8JPA1UAAYRA8CFwNOWJONl6KYBonO+fQXcCZwIPD1RAvDtJPBI7RNJeAWrAkj7dtzgKeBM4GlHBJDy7ZRg17UAcH0bAp6VOD2Z0c6KB6I/r0UI0r69bfAY4mjYKSseCD/y/3YSlsMdJu5WjINBVkMRQDpvoftPNZPRq3kFbs7WI34s29kdZPVuCcC3bgvLMNzUaCFaDUAqbxkZPjDT4rA5HN3+LsV5G8EIS2pDpbhZgKpSLIaCjA5W9YK0b/caRFNLg82oqWcYa0bzJjZXWnJVO0759p5gZzlGddtxMx6It2MgqoCVGlMF0FGw21TkC8HNoUC9gaRr2NbOO7yKEdDCC0GfplcqXIsDCXweeLonLrd0JIu/iCge/GMjmQMba9v8/28orbgnnGyLMArcXc6JceA1GWNzrXx2uU+/x13ZPmg3trbRi+gFwgyPxnKDWYn+IKM3lgtR4tDp+hbOhVmgtUbBmOB80VhQyWj4q1phbynCsemsvlwpPxIBomaVt02CxzH2AO1127WYoMhJOYxW5r568g0BVBTcUrCuhQXCLF6PQ7eg24zrgF/DMcvg7JSn0mTV4GoKoEGdTYn9Bf4L6DCOEiGKAAAAAElFTkSuQmCC',
			title : '注释',
			desc : '仅仅是注释,毫无作用'
		},{
			name : 'output',
			image : 'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAACAAAAAgCAYAAABzenr0AAAByUlEQVRYR+WXwVHDMBBF/4YD3AgHwEd3QKiA0IE7IOnAqoCkAqWDmAqACggVJJTAzRku4UYOmWVWloMZgi17bGcGdNGMrZWeVtrdL4JtXc3dI8I9gH76rWIfxSENXW0pHehpHoAwdTXMHccYx4pGLnNlAUYg3BojxtjFODPGB+Hmmw1jGCuKiubZCRCHtP1eNIH89zT3QXgy7IwXIlzYjRRC1A7wwTg5BGauELUDiPfkQrtCNAIg7neFaAzAFaJRAIE41dzrJHfieNfFrB2gMGoYz7GibbL7GwAmjQO9vN0zMDGh2YQHCt2eJKsZCFf/F+A3L9VyCV2OQMLxgKA3DPWmaJHatAbgaTbVloHFmnG9UrQSiDYBfFlcEpL0y5AuWwWQxc40B51EdUkzyqmUB6xs0wB8l3PfNYaBHgFdqx1UKYCs8KgKkLVjYFUKwJbYKN1BFQjjga/CNC4FUGXBrI0NxbmtinexokFrAJ5mnwlz8Z7oxjXQl1BsEyDJA4z3NeC3ngeM+4HJBgj3kgn3XgvONRs9IOe/VBTuoxa46wEQnN51pcKSMTAZNEcR1fc4zSFjxuNSUfDjCKyuezCyqanGeN0AQTYKPgFOSUMAph/CYQAAAABJRU5ErkJggg==',
			title : '输出',
			desc : '输出流程中的变量结果（仅测试下有用）'
		},{
			name : 'executeSql',
			image : 'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAACAAAAAgCAYAAABzenr0AAAD1ElEQVRYR7WXUXIaRxCGv4YqR2+WH2zxZukEUU5gdAKjExhfILAnMD7BohMYn8D4BEYnsHQCobfd5CHkDVIFnerZmc0sLAJjMlVUSbszPX93//13r7DnOk319JcGb0TpAOfRzyxMw0+F8WLF7SyR2T6mZdemVqrnCB+A7sZe5dE9E17X2BmhfMwSMXBb11YAzmPhg0DfnVYeFcYKkz8SGddZfJVqR6At0ClBCYP5ipttEakF4C//JnCpyt/AIE9kuCta8fuzVA34QITnCncL5aoOxAaAl6leNgS7/FSVrwvo7pvPdYDOERiJ8FZhtlKu/kzkLt5XAeA9f/CX3+SJFOH/yXWW6lCEnoFYKBexQyWAtbAf7fKAPQJRSUcJoNygfM0TsVI7+jpLdWzp8NUxKAoI8KX2YIRbwPmhOd+F2HNiasREubASDQBGCO9USdbZ3kq1TRPNfpfb9Qsc8CavWfIY17sRudnk+XzJ/bozrVQHTleUz1kiXTFUJ8JfVudZIqZwbjkjwhevePZoulSuA4tLQ36/wjDvS+IjOkF4g3KVJTKpAT41nZgrL8TEoyF8UaVCvFaqbpOVooEQ4Ver57wvv7moCN8sZVKIU8eH9X2WyKiV6i4ALuIr5VpaqZb/BIWLOHGfJ3LpvXKAsr7YGRdGM2Bn1p3YBSDstzSYMYfWDIdQBQ9RbrNE2h6A9YLzLJFBlEcX4vX9uwA4e0NVs28ASs/iXLkN1uWKPFYayrEAWErFI6kQ0IAEXbC/rQmJchMIdRQA3nEHIJCrhq0mFt2ysxXt9TgpKAFsSUElHakaiE+m5XlfXhwlAua4cl9LwjpFi8l6LACBhBtl6EUo9Wo1isUlLkMj6BJmTaHnUuWrZlcVVMqwTog8gO+BG14tv7syjHTApNuGFhMVF7X/OLK/EJVSDNOsLxdR+7wz9aukw+u3CZUrIWsq0QqTzwmMnRRXX8aaUpb+1mbkgMHQZNa3zfEc+qG5mPiY/juJLuR6YvPjEjoN6LrIrIGzAWejGfn82uT7UDex1BHy0GfxxFVpxx6E03cTnbwv14de8tS5iJxOT3xkiyN+WJj4kP5/I5lyv4B2SOXmUApuYon7+89GIxr3Niau+rHcCFWAGC+U94eOaD7nn+xDxWaHFbSfHMuDp5V0wAxhkPfk5kciYWxXoedH/ErYYztPfpqd2GdZ8V1oa2oRQZjkPbGy21he1N4CNkMU453ycQ7DH/o0iy276QisQgq1q64wJ5SzZPla+WznDv44Xb/J0vIM2o1CmEwJT4NSuq5mqYLpCsb/wGRf3vwLgODoY+vqQ1gAAAAASUVORK5CYII=',
			title : '执行SQL',
			desc : '执行sql，需配置数据源，SQL 结果默认保存到 rs。<br/>语句类型为：select，返回:List&lt;Map&lt;String,Object&gt;&gt;<br/>语句类型为：selectOne，返回:Map&lt;String,Object&gt;<br/>语句类型为：selectInt，返回:Integer<br/>语句类型为：insert、update、delete，返回:int，批量操作返回int数组<br/>sql中变量必须用 # # 包裹，如：#${title}#'
		},{
			name : 'function',
			image : 'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAACkAAAAgCAYAAACPb1E+AAAC9UlEQVRYR+2YP0zUUBjAf9+RKJPgQK6THptxERPiZOTUxEUj/tlMjCS62xoT3YARl5bJTXByBGcHISQmxhjQ6A6TPRg8JrnE62de6Z0Htne9XhMw4W1N3/u+X7//rwJgzeokygRQMs+HYSksBsr0liNrYrk6gTB3GMBiGNZ9W4al6OqiCOOqfFGYKkD1oIEVRkRwQw5l2FhyCWEMZdp3ZOqgARv6LU/1CDIPbxxZMg8rhmUxj5gcdHWw6khiJSh6+lVgAGXMd2S90/79H9czpOXpd+CsKk7FEe8fBab2whwCdeF6n/ISOFUPuLT1RFbSWLsnSMvTOVUmREJVM74tz1uVGov1C6tR9/rs2zJqefoL6FfYDpSy6SKdQDNDGkAI2yeqvKk4ci/GilMIk40aZ1w95OpIQVgWOKFQDZTLnUAzQbYCorz2HQlhW5flakmFVYFBVWYrjtiN9yEoLIkwkAa0a0jL0x8m4SLrxAKGGenqPMIDVbZrUNqfWE1Qk1AFqAc83HLkVZzrs0AGgKhQDwJG41xluVpGeB99SGKLtTx9i3LTJFUAC5u23MkFcsjTZwWYFjie5CrLUwNYRtnwHYkd+fbENHyr/eZG9als5AJphLSLqdZxL1BubzqyGFP3mkmXFNN74jtrMW8FRdgB7u4EfGiWHGXZd6QcA7iCcBEz1yQkXa7F3ID2wUeEY0HATJ9wRoVxo6SunI+N18gqCu8qtlzrVCNzaYtFVx8BVwJ4UYB5Ec4pfKrYciEOoOiqjXC1ptxv10pzcXccQBQC5VqdhaQkSGO5XN2dRWGWM13XySxKej1zBNmrBRvnYy25fyDIS1kWOdG49zNqseG92xPhcSRsqWuhgoXSn3jOFH3F71Kuaatha91RTpp7d0lhzYxQXQra3W66yO4AHL86vW+nNOpOofgI9JaZAzOAmt80p9tAmgFivlu5Aaw1ZoB2Nkglt/kHJNmSsf08lfBoU2pIy9W/14JuNCTs9e3olpRC1n8B+Qd0Dhp9ddQMugAAAABJRU5ErkJggg==',
			title : '执行函数',
			desc : '单独执行函数方法，结果不保存为变量'
		},{
			name : 'branch',
			image : 'docs/images/course/shape-forkjoin.png',
			title : '条件分支',
			desc : '按规则顺序选择出线，未命中时走默认分支'
		},{
			name : 'control',
			image : 'docs/images/course/shape-arrow.png',
			title : '流程控制',
			desc : '结束分支、控制逐条循环与分页，或结束任务'
		},{
			name : 'extract',
			image : 'docs/images/course/shape-function.png',
			title : '数据提取',
			desc : '共用一份输入，按多条 CSS、XPath、JSONPath 或正则规则输出变量'
		},{
			name : 'transform',
			image : 'docs/images/course/shape-var.png',
			title : '数据处理',
			desc : '映射和校验字段，筛选、去重或排序对象列表'
		},{
			name : 'pagination',
			image : 'docs/images/course/shape-loop.png',
			title : '分页采集',
			desc : '支持固定页数、列表、条件、游标及手动判定'
		},{
			name : 'pageDecision',
			image : 'docs/images/course/shape-forkjoin.png',
			title : '分页判定',
			desc : '根据列表响应决定是否继续翻页'
		},{
			name : 'process',
			image : 'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAACAAAAAgCAYAAABzenr0AAACMklEQVRYR+2WwXHTQBSGv+fMkNwIB7BvMRVgV0DoIFRAUoGlCpJUsKICnApCB4QKcCrAvslwwEebGfyYp2g1QgmytBmPOaCjtLv/t+/9+neFHT+yY31aAxw6PdwXzgVOgH5lA1OEcTqSy6Ybaw3QdZqIMKoTUOX9PJaoCUQIwEKEp7+U4fdYJmWR504He8IXYJpG8tK+9RJVP0ZhIkKSjuTKv9sOgDJLY8naUwYog6yUN4tYFq0Bek4vEM5ry6tcprFclMeYd57AcQcShCOrxjySYWsAWzTzgZlQOPoDRJkB46p4FeQAJtlc5SwIoIm56sa8cHrSEa4zTzx2sZD51o4D4YfN3QlAz2kf4evOAIoWKLetKxCShD2np2ksY9txXn7Lin6QCdsmoYkjfFgqz/Y7vBYlMXFVbuexDB6sQNdphPBOYOBNlkaSje06bZyEXrxqVBNfwfG9IMrL+6ksHASQJ2EVwIQFEt+OeybsOrWsfoUyW0P0E26MsryDtknoIXwFq9UoWmBlF8GZ+BIGVeHyxLZJWDZhHUC2+7Xy9lssH0MCJmROUQF/aplb63YfIlI3598B8AbcWQsKE8J0qQx9G3pO7Xg99WUMScJGLchD5u43hKkK0WrN5/zUGqeRnBV3gW3dCbPdwU0OUQXPINokYRPDPhjF9t8qWC5YNe4e5cpa0QigdCfcBLHxNMx+z1zcFmubhI8HqJiw8EHgnfCvSbiJdFvfN7ZgW8J+3f8AvwFIqFFyobd5IgAAAABJRU5ErkJggg==',
			title : '子流程',
			desc : '执行其他spiderFlow流程，可同步等待子流程完成'
		}];
		var groups = [
			['采集与数据',['request','variable','extract','transform','function']],
			['流程控制',['branch','control','loop','pagination','pageDecision','forkJoin','process']],
			['存储与辅助',['executeSql','output','comment']]
		];
		var sections = {};
		function section(title){
			if(!sections[title]){
				var $section = $('<details open>').appendTo(container);
				$('<summary>').text(title).appendTo($section);
				sections[title] = $section;
			}
			return sections[title];
		}
		$('<input type="search" placeholder="搜索节点" aria-label="搜索节点">').appendTo(container).on('input',function(){
			var query = this.value.trim().toLowerCase();
			$(container).find('details').each(function(){
				var count = 0;
				$(this).find('.shape-item').each(function(){
					var show = ($(this).text() + ' ' + this.dataset.shape).toLowerCase().indexOf(query) >= 0;
					$(this).toggle(show);
					if(show){ count++; }
				});
				$(this).toggle(count > 0);
				if(query && count){ this.open = true; }
			});
		});
		var addShape = function(shape){
			var image = new Image();
			image.src = shape.image;
			image.title = shape.title;
			image.id = shape.name;
			image.onclick = function (ev) {
				if(shape.desc){
					layer.tips("(" + shape.name + ")" + shape.title + "<hr/>" + shape.desc, '#' + shape.name,{
						tips: [1, '#3595CC'],
						area: ['auto', 'auto'],
						time: 4000
					});
				}
			}
			if(!shape.hidden){
				var group = groups.find(function(entry){ return entry[1].indexOf(shape.name) >= 0; });
				var $item = $('<div class="shape-item">').attr('data-shape',shape.name).append(image);
				$('<span>').text(shape.title).appendTo($item);
				section(group ? group[0] : '扩展').append($item);
			}
			
			if(!shape.disabled){
				editor.addShape(shape.name,shape.title || 'Label',image,shape.defaultAdd);
			}
		}
		addShape(shapes[0]);
		groups.forEach(function(group){
			group[1].forEach(function(name){
				addShape(shapes.find(function(shape){ return shape.name === name; }));
			});
		});
		$.ajax({
			url : 'spider/shapes',
			type : 'post',
			dataType : 'json',
			async :false,
			success : function(shapeExts){
				for(var i =0,len = shapeExts.length;i<len;i++){
					var shape = shapeExts[i];
					addShape(shape);
					resizeSlideBar();
				}
			}
		})
	}
});

/**
 * 绑定工具条点击事件
 */
function bindToolbarClickAction(editor){
	$(".xml-container textarea").bind('input propertychange',function(){
		editor.setXML($(this).val());
		editor.onSelectedCell();
	})
	$(".properties-container").on('click','.extract-add',function(){
		appendConfigRow('extract-row','extract-rules');
		refreshNodeOptions();
		layui.form.render('select');
		serializeForm();
		$('#extract-rules [name=resultName]').last().focus();
	}).on('click','.extract-remove',function(){
		$(this).closest('.extract-rule').remove();
		serializeForm();
	}).on('click','.extract-options',function(){
		var $extra = $(this).closest('.extract-rule').find('.extract-extra').toggle();
		$(this).attr('aria-expanded',String($extra.is(':visible')));
	}).on('click','.extract-preview',function(){
		previewExtract(this);
	}).on('click','.branch-add',function(){
		appendConfigRow('branch-row','branch-rules');
		layui.form.render('select');
		serializeForm();
	}).on('click','.branch-remove',function(){
		$(this).closest('.branch-rule').remove();
		serializeForm();
	}).on('click','.transform-add-field',function(){
		appendConfigRow('transform-field-row','transform-fields');
		layui.form.render('select');
		serializeForm();
	}).on('click','.transform-remove-field',function(){
		$(this).closest('tr').remove();
		serializeForm();
	}).on('click','.transform-preview',function(){
		serializeForm();
		var button = this;
		var $container = $(button).closest('.layui-tab-item');
		var $result = $container.find('.transform-preview-result').text('正在试跑…');
		var cell = editor.getModel().getCell($('.properties-container').attr('data-cellid'));
		button.disabled = true;
		$.ajax({
			url : 'spider/transform/preview',
			type : 'POST',
			dataType : 'json',
			data : {
				configuration : JSON.stringify(cell.data.object),
				sample : $container.find('#transform-sample').val()
			},
			success : function(response){
				$result.empty();
				if(response.code != 1){
					$result.text(response.message || '试跑失败');
					return;
				}
				var value = response.data;
				var json = value !== null && typeof value === 'object' ? value : null;
				renderCopyableValue($result[0], JSON.stringify(value, null, 2), json);
			},
			error : function(){
				$result.text('试跑请求失败，请检查服务连接');
			},
			complete : function(){
				button.disabled = false;
			}
		});
	});
	$(".toolbar-container").on('click','.btn-delete',function(){
		editor.deleteSelectCells();
	}).on("click",".btn-selectAll",function(){
		editor.execute('selectAll');
	}).on('click',".btn-undo",function(){
		editor.execute('undo');
	}).on('click',".btn-redo",function(){
		editor.execute('redo');
	}).on('click',".btn-cut",function(){
		editor.execute('cut');
	}).on('click',".btn-copy",function(){
		editor.execute('copy');
	}).on('click',".btn-paste",function(){
		editor.execute('paste');
	}).on('click',".btn-console-xml",function(){
		console.log(editor.getXML());
	}).on('click',".btn-edit-xml",function(){
		$(".editor-container").hide();
		$(".xml-container textarea").val(editor.getXML());
		$(".xml-container").show();
		$(this).removeClass('btn-edit-xml').addClass('btn-graphical-xml');
	}).on('click',".btn-graphical-xml",function(){
		$(".editor-container").show();
		$(".xml-container").hide();
		$(this).removeClass('btn-graphical-xml').addClass('btn-edit-xml');
//		editor.setXML($(".xml-container textarea").val());
//		editor.onSelectedCell();
	}).on('click','.btn-stop:not(.disabled)',function () {
		if(!socket || socket.readyState !== 1){ return; }
		socket.send(JSON.stringify({
			eventType : 'stop'
		}));
	}).on('click','.btn-resume:not(.disabled)',function () {
		if(!socket || socket.readyState !== 1){ return; }
		$(this).addClass('disabled')
		$(".spiderflow-debug-tooltip").remove();
		socket.send(JSON.stringify({
			eventType : 'resume'
		}));
	}).on('click','.btn-test:not(.disabled)',function(){
		runSpider(false);
	}).on('click','.btn-debug:not(.disabled)',function(){
		runSpider(true);
	}).on('click',".btn-return",function(){
		parent.openTab('爬虫列表','welcome','spiderList.html')
	}).on('click','.btn-save',function(){
		Save();
	}).on('click','.btn-dock-right',function(){
		$('.main-container').addClass('right');
		$('.main-container .properties-container').width('40%');
		$('.main-container .resize-container').attr('style','top:0px;left:auto;');
		layui.table.resize('spider-variable');
		var resize = $('.resize-container')[0]
		resize.onmousedown = function(e){
			var startX = e.clientX;
			resize.left = resize.offsetLeft;
			var box = $("body")[0];
			document.onmousemove = function(e){
				layui.table.resize('spider-variable');
				var endX = e.clientX;
				var moveLen = resize.left + (endX - startX);
				var maxT = box.clientWidth - resize.offsetWidth;
				if(moveLen<150) moveLen = 150;
				if(moveLen>maxT-150) moveLen = maxT-150;
				if(box.clientWidth - moveLen < 400 || box.clientWidth - moveLen > 800){
				return;
				}
				resize.style.left = moveLen + 'px';
				$(".editor-container").css('right',($('body').width() - moveLen) + 'px')
				$(".properties-container").width(box.clientWidth - moveLen - 5);
				$(".xml-container").width($(".main-container").width() - $(".properties-container").width() - $(".sidebar-container").width() + 8);
			}
			document.onmouseup = function(evt){
				document.onmousemove = null;
				document.onmouseup = null;
				resize.releaseCapture && resize.releaseCapture();
			}
			resize.setCapture && resize.setCapture();
			return false;
		}
	}).on('click','.btn-dock-bottom',function(){
		$('.main-container').removeClass('right');
		resizeSlideBar();
		$('.properties-container').height(200).width('100%');
		$('.sidebar-container').css('bottom','200px');
		$('.editor-container').css({bottom:'200px',right:''});
		$('.xml-container').css('width','');
		$('.main-container .resize-container').attr('style','left:0px;top:auto;bottom:190px');
		var resize = $('.resize-container')[0]
		resize.onmousedown = function(e){
			var startY = e.clientY;
			resize.top = resize.offsetTop;
			var box = $("body")[0];
			var maxT = box.clientHeight;
			document.onmousemove = function(e){
			  var moveLen = e.clientY;
			  if(moveLen<250) moveLen = 250;
			  if(moveLen>maxT-150) moveLen = maxT-150;
			  resize.style.top = moveLen + 'px';
			  resizeSlideBar();
			  $(".editor-container,.sidebar-container,.xml-container").css('bottom',($('body').height() - moveLen) + 'px');
			  $(".properties-container").height(box.clientHeight - moveLen - 5);
			}
			document.onmouseup = function(evt){
				document.onmousemove = null;
				document.onmouseup = null;
				resize.releaseCapture && resize.releaseCapture();
			}
			resize.setCapture && resize.setCapture();
			return false;
		}
	})
	$('.btn-dock-bottom').click();
}
function traceStatus(event){
	var labels = {
		'completed' : '执行成功',
		'failed' : '执行失败',
		'matched' : '条件命中',
		'not-matched' : '条件未命中',
		'exception-flow' : '异常流转不匹配',
		'pagination-phase' : '分页阶段不匹配',
		'error' : '条件计算失败'
	};
	return labels[event.status] || event.status;
}
function traceTitle(event){
	var node = event.nodeName || event.nodeId;
	return event.kind == 'edge' ? (event.fromName || event.fromId) + ' → ' + node : node;
}
function traceBounds(testWindow){
	var width = window.innerWidth;
	var height = window.innerHeight;
	var panel = testWindow.getBoundingClientRect();
	var buttons = testWindow.querySelector('.layui-layer-btn').getBoundingClientRect();
	var gap = 10;
	// 优先与日志并排，窄屏时使用按钮栏上方或下方的可用空间
	var left = gap;
	var top = gap;
	var w = Math.min(760, width - gap * 2);
	var h = Math.min(540, height - gap * 2);
	if(panel.left >= 440 + gap * 2){
		w = Math.min(w, panel.left - gap * 2);
		left = panel.left - w - gap;
	}else if(width - panel.right >= 440 + gap * 2){
		left = panel.right + gap;
		w = Math.min(w, width - left - gap);
	}else{
		if(height - panel.bottom >= 300 || height - panel.bottom > buttons.top){
			top = panel.bottom + gap;
			h = Math.min(h, height - top - gap);
		}else{
			h = Math.min(h, buttons.top - gap * 2);
		}
	}
	return {left:left, top:top, width:w, height:h};
}
function openExecutionTrace(events, testWindow, onClose){
	var content = '<div class="execution-trace">' +
		'<div class="execution-trace-filters"><select class="layui-input" aria-label="事件类型">' +
		'<option value="">全部事件</option><option value="node">节点</option><option value="edge">连线</option></select>' +
		'<input class="layui-input" type="search" placeholder="按节点或结果筛选" aria-label="筛选运行轨迹"></div>' +
		'<div class="execution-trace-limit" role="status"></div>' +
		'<ul class="execution-trace-list"></ul><div class="execution-trace-detail"></div></div>';
	var bounds = traceBounds(testWindow);
	// 让 Layui 创建并挂载弹窗，再绑定实际显示的轨迹列表和筛选控件
	var index = layui.layer.open({
		type : 1,
		title : '运行轨迹',
		content : content,
		area : [bounds.width + 'px', bounds.height + 'px'],
		offset : [bounds.top + 'px', bounds.left + 'px'],
		shade : 0,
		end : function(){
			$(window).off('resize',reposition);
			onClose();
		}
	});
	function reposition(){
		layui.layer.style(index,traceBounds(testWindow));
	}
	$(window).on('resize',reposition);
	var $content = $('#layui-layer' + index).find('.execution-trace');
	var $list = $content.find('.execution-trace-list');
	var $detail = $content.find('.execution-trace-detail');
	var $limit = $content.find('.execution-trace-limit');
	var $kind = $content.find('select');
	var $query = $content.find('input');
	function append(event){
		if(event.kind == 'limit'){
			$limit.text('已保留前 ' + event.count + ' 条事件，本次运行继续执行。');
			return;
		}
		var title = traceTitle(event);
		var status = traceStatus(event);
		var query = $query.val().trim().toLowerCase();
		if(($kind.val() && event.kind != $kind.val()) ||
				(query && (title + ' ' + status).toLowerCase().indexOf(query) < 0)){
			return;
		}
		var elapsed = event.kind == 'node' ? ' · ' + event.durationMs.toFixed(1) + ' ms' : '';
		var $row = $('<li>');
		$('<button type="button" class="layui-btn layui-btn-primary layui-btn-fluid">')
			.text('#' + event.sequence + '  ' + title + ' · ' + status + elapsed)
			.on('click',function(){
				$list.find('button[aria-pressed=true]').attr('aria-pressed','false');
				$(this).attr('aria-pressed','true');
				$detail.empty();
				var data = event.kind == 'node'
					? {'输入变量': event.input, '执行后变量': event.output}
					: {'起点': event.fromId, '终点': event.nodeId, '条件': event.condition || '直接流转'};
				if(event.error){
					data['异常'] = event.error;
				}
				renderCopyableValue($detail[0], JSON.stringify(data, null, 2), data);
			}).appendTo($row);
		$list.append($row);
	}
	function refresh(){
		$list.empty();
		$detail.empty();
		$limit.empty();
		events.forEach(append);
	}
	$kind.on('change',refresh);
	$query.on('input',refresh);
	refresh();
	return {index : index, append : append, refresh : refresh};
}
function checkNodeSettings(onlyId){
	var cells = editor.getModel().cells;
	for(var id in cells){
		var cell = cells[id];
		if(!cell.data || (onlyId && id !== onlyId)){ continue; }
		var data = cell.data.object;
		var error = '';
		if(data.shape == 'request' && (data.responseName || 'resp').trim() == (data.resultName || 'requestResult').trim()){
			error = '响应变量和结果变量需要使用不同名称';
		}
		if(data.shape == 'extract'){
			error = validateExtract(data);
		}
		if(data.shape == 'branch'){
			var names = (data.route || []).map(function(name){ return name.trim(); });
			if(!names.length || names.some(function(name,i){ return !name || !data.left || !(data.left[i] || '').trim(); })){
				error = '请填写分支名和判断变量';
			}else if((cell.edges || []).some(function(edge){
				return edge.source === cell && edge.value && names.indexOf(edge.value.trim()) < 0;
			})){
				error = '出线名称与分支名不匹配，请检查连线';
			}
		}
		if(data.shape == 'pagination' && data.stopMode && data.stopMode != 'manual'){
			if(data.stopMode == 'count'){
				if(!(Number(data.maxPages) > 0)){ error = '固定页数需要设置最多处理页数'; }
			}else if(!cells[data.checkNode] || !(data.checkValue || '').trim()){
				error = '请选择判定位置并填写判定值';
			}
		}
		if(error){
			editor.selectCell(cell);
			layui.layer.msg(error);
			return false;
		}
	}
	return true;
}
function runSpider(debug, options){
	if($('.layer-test').length){ layui.layer.msg('请先关闭当前测试窗口'); return; }
	options = options || editorTools.defaults();
	function startRun(){
		editorTools.resetTrace();
		socket.send(JSON.stringify($.extend({}, options, {
			eventType : debug ? 'debug' : 'test',
			message : editor.getXML()
		})));
	}
	var finished = false;
	var caption = options.allowWrites ? '测试 · 真实写入' : '测试 · 写入预览';
	validXML(function(){
		if(!checkNodeSettings(options.mode === 'single' ? options.nodeId : null)){ return; }
		$(".btn-debug,.btn-test,.btn-resume").addClass('disabled');
		$(".btn-stop").removeClass('disabled');
		var LogViewer;
		var tableMap = {};
		var traceEvents = [];
		var traceView;
		var traceButton;
		var $controls;
		var trimmed = false;
		var controlState;
		function onTrim(){
			if(trimmed){ return; }
			trimmed = true;
			updateTitle();
		}
		function updateTitle(){
			var $title = $controls.closest('.layer-test').find('.layui-layer-title');
			var status = controlState ? ' · ' + taskStateText(controlState) : '';
			$title.text(caption + status + (trimmed ? ' · 仅显示近期记录' : ''))
				.attr('title',controlState && controlState.message || '');
		}
		function updateControl(state){
			controlState = state;
			updateTitle();
			renderTaskControl($controls,state,function(action,token){
				if(socket && socket.readyState === 1){
					socket.send(JSON.stringify({eventType:'control',action:action,token:token}));
				}
			});
		}
		function addTab(title, active){
			var $tab = $(".test-window-container .output-container .layui-tab");
			var $titles = $tab.find('.layui-tab-title');
			var $items = $tab.find('.layui-tab-content');
			active = active || !$titles.children().length;
			if(active){
				$titles.children().removeClass('layui-this');
				$items.children().removeClass('layui-show');
			}
			$('<li>').text(title).toggleClass('layui-this',active).appendTo($titles);
			return $('<div class="layui-tab-item">').toggleClass('layui-show',active).appendTo($items);
		}
		function showNodeResult(result){
			var active = !!result.error || !tableMap['output-' + options.nodeId];
			var $panel = addTab(result.error ? '节点结果 · 失败' : '节点结果',active).addClass('node-result');
			if(result.notice){ $panel.text(result.notice); return; }
			function row(name,value){
				var text = typeof value === 'string' ? value : JSON.stringify(value);
				var $row = $('<button type="button">').appendTo($panel);
				$('<strong>').text(name).appendTo($row);
				$('<span>').text(text === '' ? '""' : text).appendTo($row);
				$row.on('click',function(){ onCanvasViewerClick({text:text},'节点结果'); });
			}
			if(result.error){ row('执行异常',result.error.join('\n')); }
			var keys = Object.keys(result.variables);
			keys.forEach(function(key){ row(key,result.variables[key]); });
			if(!keys.length && !result.error){ $panel.text('执行完成，当前没有变量'); }
		}
		function clearOutput(){
			for(var tableId in tableMap){
				tableMap[tableId].instance.destory();
			}
			tableMap = {};
			$('.test-window-container .output-container').find('.layui-tab-title,.layui-tab-content').empty();
		}
		var testWindowIndex = layui.layer.open({
			id : 'test-window',
			type : 1,
			skin : 'layer-test',
			content : '<div class="test-window-container"><div class="output-container"><div class="layui-tab layui-tab-fixed layui-tab-brief"><ul class="layui-tab-title"></ul><div class="layui-tab-content"></div></div></div><canvas class="log-container" width="677" height="100"></canvas></div>',
			area : ["680px","400px"],
			shade : 0,
			offset : 'rt',
			maxmin :true,
			maxWidth : 700,
			maxHeight : 400,
			title : caption,
			btn : ['关闭','显示/隐藏输出','显示/隐藏日志','停止'],
			btn2 : function(){
				var $output = $(".test-window-container .output-container");
				var $log = $(".test-window-container .log-container");
				if($output.is(":hidden")){
					$output.show();
					$output.find("canvas").each(function(){
						if($log.is(":hidden")){
							this.height = 290;
						}else{
							this.height = 200;
						}
					})
					$log.attr('height',100)
					LogViewer.resize();
					for(var tableId in tableMap){
						tableMap[tableId].instance.resize();
					}
				}else{
					$output.hide();
					$log.attr('height',320);
					LogViewer.resize();
					for(var tableId in tableMap){
						tableMap[tableId].instance.resize();
					}
				}
				return false;
			},
			btn3 : function(){
				var $output = $(".test-window-container .output-container");
				var $log = $(".test-window-container .log-container");
				if($log.is(":hidden")){
					$log.show();
					$log.attr('height',$output.is(":hidden") ? 320 : 100)
					$output.find("canvas").each(function(){
						this.height = 200;
					});
					LogViewer.resize();
					for(var tableId in tableMap){
						tableMap[tableId].instance.resize();
					}
				}else{
					$log.hide();
					$output.find("canvas").each(function(){
						this.height = 320;
					});
					LogViewer.resize();
					for(var tableId in tableMap){
						tableMap[tableId].instance.resize();
					}
				}
				return false;
			},
			btn4 : function(){
				var $btn = $("#layui-layer" + testWindowIndex).find('.layui-layer-btn3');
				if(!socket || socket.readyState !== 1){ layui.layer.msg('连接尚未就绪'); return false; }
				if($btn.html() == '停止'){
					socket.send(JSON.stringify({
						eventType : 'stop'
					}));
				}else{
					if(options.allowWrites && !window.confirm('此次重新执行将允许真实写入，是否继续？')){ return false; }
					serializeForm();
					if(!checkNodeSettings(options.mode === 'single' ? options.nodeId : null)){ return false; }
					$(".btn-debug,.btn-test,.btn-resume").addClass('disabled');
					$(".btn-stop").removeClass('disabled');
					trimmed = false;
					updateControl({status:'running'});
					clearOutput();
					LogViewer.clear();
					$btn.closest('.layer-test').find('.layui-layer-btn input').val('');
					traceEvents.length = 0;
					traceButton.text('运行轨迹');
					if(traceView){
						traceView.refresh();
					}
					finished = false;
					startRun();
					$btn.html('停止');
				}
				return false;
			},
			end : function(){
				if(traceView){
					layui.layer.close(traceView.index);
				}
				if(socket){
					socket.onmessage = socket.onopen = socket.onclose = socket.onerror = null;
					if(!finished || !editorTools.hasSnapshot()){
						editorTools.finished(null);
						socket.close();
					}
					$(".spiderflow-debug-tooltip").remove();
					$(".btn-stop,.btn-resume").addClass('disabled');
					$(".btn-test,.btn-debug").removeClass('disabled')
				}
				if(LogViewer){
					LogViewer.destory();
				}
				clearOutput();
			},
			success : function(layero,index){
				var logElement = $(".test-window-container .log-container")[0];
				var colors = {
					'array' : '#2a00ff',
					'object' : '#2a00ff',
					'boolean' : '#600100',
					'number' : '#000E59'
				}
				LogViewer = new CanvasViewer({
					element : logElement,
					onTrim : onTrim,
					onClick : function(e){
						onCanvasViewerClick(e,'日志');
					}
				});
				$(layero).find(".layui-layer-btn")
					.append('<div class="layui-inline"><input type="text" class="layui-input" placeholder="输入关键字过滤日志"/></div>')
					.on("keyup","input",function(){
						LogViewer.filter(this.value);
					});
				$controls = $('<span class="task-controls">').insertBefore($(layero).find('.layui-layer-btn .layui-inline'));
				traceButton = $('<button type="button" class="trace-button">运行轨迹</button>')
					.on('click',function(){
						if(!traceView){
							traceView = openExecutionTrace(traceEvents,layero[0],function(){traceView = null;});
						}
					}).insertBefore($(layero).find('.layui-layer-btn .layui-inline'));
				socket = createWebSocket({
					reuse : socket,
					onopen : function(){
						updateControl({status:'running'});
						startRun();
					},
					onclose : function(){
						updateControl(null);
						$('.spiderflow-debug-tooltip').remove();
						$(layero).find('.layui-layer-btn3').hide();
						var notice = finished ? '连接已关闭，请重新打开测试' : '连接已断开，运行状态未知，请检查日志后再试';
						$(layero).find('.layui-layer-title').text(notice);
						if(!finished && options.nodeId && !$(layero).find('.node-result').length){
							showNodeResult({notice:notice});
						}
					},
					onmessage : function(e){
						var event = JSON.parse(e.data);
						var eventType = event.eventType;
						var message = event.message;
						if(eventType == 'control'){
							updateControl(message);
						}else if(eventType == 'finish'){
							finished = true;
							if(options.nodeId && !$('.test-window-container .node-result').length){
								showNodeResult({notice:'本次运行未收到节点结果，请查看运行轨迹和日志'});
							}
							editorTools.finished(message);
							updateControl(null);
							$(".spiderflow-debug-tooltip").remove();
							$("#layui-layer" + testWindowIndex).find('.layui-layer-btn3').html('重新开始');
							$(".btn-stop,.btn-resume").addClass('disabled');
							$(".btn-test,.btn-debug").removeClass('disabled')
						}else if(eventType == 'error'){
							if(options.nodeId && !$('.test-window-container .node-result').length){
								showNodeResult({error:[message || '运行失败'],variables:{}});
							}else{
								layui.layer.msg($('<div>').text(message || '运行失败').html());
							}
						}else if(eventType == 'trace'){
							editorTools.record(message);
							traceEvents.push(message);
							traceButton.text('运行轨迹 (' + traceEvents.length + ')');
							if(traceView){
								traceView.append(message);
							}
						}else if(eventType == 'nodeResult'){
							showNodeResult(message);
						}else if(eventType == 'output'){
							var tableId = 'output-' + message.nodeId;
							if(!tableMap[tableId]){
								var cell = editor.getModel().cells[message.nodeId];
								var $item = addTab(cell && cell.value || '输出-' + message.nodeId);
								var $table = $('<canvas width="677" height="200"/>').appendTo($item);
								tableMap[tableId] = {index:0};
								tableMap[tableId].instance = new CanvasViewer({
									element : $table[0],
									onTrim : onTrim,
									grid : true,
									header : true,
									style : {
										font : 'bold 13px Consolas'
									},
									onClick : function(e){
										onCanvasViewerClick(e,'表格');
									}
								})
								var texts = [new CanvasText({
									text : '序号',
									maxWidth : 100
								})];
								for(var i =0,len = message.outputNames.length;i<len;i++){
									texts.push(new CanvasText({
										text : message.outputNames[i],
										maxWidth : 200,
										click : true
									}));
								}
								tableMap[tableId].instance.append(texts);
							}
							var texts = [new CanvasText({
								text : ++tableMap[tableId].index,
								maxWidth : 200,
								click : true
							})];
							for(var i =0,len = message.outputNames.length;i<len;i++){
								var displayText = message.values[i];
								var variableType = 'string';
								if(Array.isArray(displayText)){
									variableType = 'array';
									displayText = JSON.stringify(displayText);
								}else{
									variableType = typeof displayText;
									if(variableType == 'object'){
										displayText = JSON.stringify(displayText);
									}
								}
								texts.push(new CanvasText({
									text : displayText,
									maxWidth : 200,
									color : colors[variableType] || 'black',
									click : true
								}));
							}
							tableMap[tableId].instance.append(texts);
							tableMap[tableId].instance.scrollTo(-1);
						}else if(eventType == 'log'){
							var texts = [];
							var defaultColor = message.level == 'error' ? 'red' : '';
							texts.push(new CanvasText({
								text : message.level,
								color : defaultColor
							}));
							texts.push(new CanvasText({
								text : event.timestamp,
								color : defaultColor
							}));
							var temp = String(message.message == null ? "" : message.message).split("{}");
							message.variables = message.variables || [];
							for(var i=0,len=temp.length;i<len;i++){
								if(temp[i]!=''){
									texts.push(new CanvasText({
										text : temp[i],
										click : true,
										color : defaultColor
									}))
								}
								var object = message.variables[i];
								if(object != undefined){
									var variableType = '';
									var displayText = object;
									if(Array.isArray(object)){
										variableType = 'array';
										displayText = JSON.stringify(displayText);
									}else{
										variableType = typeof object;
										if(variableType == 'object'){
											displayText = JSON.stringify(displayText);
										}
									}
									texts.push(new CanvasText({
										text : displayText,
										maxWidth : 330,
										color : colors[variableType] || '#025900',
										click : true
									}))
								}
							}
							LogViewer.append(texts);
							LogViewer.scrollTo(-1);
						}else if(eventType == 'debug'){
							$(".btn-resume").removeClass('disabled');
							showDebugValue(message);
						}
					}
				});
			}
		})
	});
}
function showDebugValue(message){
	var cell = editor.graph.model.cells[message.nodeId];
	if(cell){ editor.selectCell(cell); }
	var $panel = $('.properties-container');
	var type = message.event;
	var key = String(message.key);
	var tabs = {'request-result':0,'request-parameter':1,'request-cookie':2,'request-header':3,'request-body':4};
	var $target = $();
	if(cell && $panel.attr('data-cellid') === String(message.nodeId)){
		if(Object.prototype.hasOwnProperty.call(tabs,type)){
			$panel.find('.layui-tab-title').first().children('li').eq(tabs[type]).click();
		}
		// 直接比较字段值，保留参数名中的点号、方括号和引号
		if(type === 'transform-result'){
			$target = $panel.find('[data-transform-result]');
		}else if(type === 'request-result'){
			$target = $panel.find('[data-request-debug]').filter(function(){
				return this.getAttribute('data-request-debug') === key;
			});
		}else{
			$target = $panel.find('.layui-table-cell input:visible').filter(function(){
				return this.value === key;
			});
		}
		if(!$target.length){
			$target = $panel.find('input[name], [codemirror]').filter(function(){
				return this.name === key || this.getAttribute('codemirror') === key;
			});
		}
	}
	$('.spiderflow-debug-tooltip').remove();
	var $tooltip = $('<div class="spiderflow-debug-tooltip">').appendTo(document.body);
	var $content = $('<div class="content">').appendTo($tooltip);
	$('<strong>').text(key).appendTo($content);
	var $value = $('<div class="message-content" tabindex="0">').appendTo($content);
	var value = message.value;
	var isJson = value !== null && typeof value === 'object';
	renderCopyableValue($value[0],isJson ? JSON.stringify(value,null,2) : String(value),isJson ? value : null);
	// 节点配置可能仍在异步加载，此时独立展示断点值
	var target = $target.filter(':visible')[0];
	if(target){ target.scrollIntoView({block:'nearest'}); }
	var rect = target && target.getBoundingClientRect();
	var left = rect ? rect.left + rect.width / 2 : 12;
	var top = rect ? rect.top - $tooltip.outerHeight() : 60;
	$tooltip.css({
		position:'fixed',
		left:Math.max(4,Math.min(left,window.innerWidth - $tooltip.outerWidth() - 8)),
		top:Math.max(4,Math.min(top,window.innerHeight - $tooltip.outerHeight() - 8))
	});
}
function renderCopyableValue(container,text,json){
	var button = document.createElement('button');
	button.type = 'button';
	button.className = 'layui-btn layui-btn-primary layui-btn-xs';
	button.textContent = '复制内容';
	button.onclick = function(){
		layui.layer.msg(copyPlainText(text) ? '已复制' : '复制失败，请选中文本后复制');
	};
	container.appendChild(button);
	var value = document.createElement(json ? 'div' : 'pre');
	value.className = 'message-value';
	container.appendChild(value);
	if(json){
		jsonTree.create(json,value);
	}else{
		value.textContent = text;
	}
}
//最近点击打开的弹窗
var index;
function onCanvasViewerClick(e,source){
	var text = e.text;
	var json = null;
	try {
		var value = JSON.parse(text);
		if(value !== null && typeof value === 'object'){
			json = value;
		}
	} catch (ignored) {
		// 普通文本直接显示
	}
	layer.close(index);
	var viewport = document.documentElement;
	var width = Math.min(700, Math.floor(viewport.clientWidth * 0.9));
	var height = Math.min(json ? 500 : 400, Math.floor(viewport.clientHeight * 0.85));
	index = layer.open({
	  type : 1,
	  title : source +'内容',
	  skin : 'layer-value-preview',
	  content : '<div class="message-content" tabindex="0"></div>',
	  shade : 0,
	  area : [width + 'px', height + 'px'],
	  maxmin : true,
	  resize : false,
	  moveOut : true,
	  moveEnd : function(dom){
		 var titleHeight = dom.find('.layui-layer-title').outerHeight();
		 dom.css({
			 left : Math.max(0, Math.min(parseFloat(dom.css('left')), viewport.clientWidth - dom.outerWidth())),
			 top : Math.max(0, Math.min(parseFloat(dom.css('top')), viewport.clientHeight - titleHeight))
		 });
	  },
	  success : function(dom){
		 var content = $(dom).find(".message-content")[0];
		 renderCopyableValue(content, text, json);
		 var title = dom.find('.layui-layer-title')[0];
		 // 最大化时保留视口位置和窗口控件
		 title.addEventListener('mousedown',function(event){
			 if(dom.find('.layui-layer-max').hasClass('layui-layer-maxmin')){
				 event.stopImmediatePropagation();
			 }
		 },true);
		 content.focus({preventScroll:true});
	  }
	});
}
function createWebSocket(options){
	options = options || {};
	var socket;
	if(options.reuse && options.reuse.readyState === 1){
		socket = options.reuse;
	}else if(location.host === 'demo.spiderflow.org'){
		socket = new WebSocket(options.url || 'ws://49.233.182.130:8088/ws');
	}else{
		socket = new WebSocket(options.url || (location.origin.replace("http",'ws') + '/ws'));
	}
	socket.onopen = options.onopen;
	socket.onmessage = options.onmessage;
	socket.onerror = options.onerror || function(){
		layui.layer.msg('WebSocket 连接失败');
	}
	socket.onclose = function(){
		if(socket !== window.socket){ return; }
		if(options.onclose){ options.onclose(); }
		editorTools.finished(null);
		$('.btn-test,.btn-debug').removeClass('disabled');
		$('.btn-stop,.btn-resume').addClass('disabled');
	};
	if(socket === options.reuse){
		setTimeout(function(){
			if(socket.readyState === 1 && socket.onopen === options.onopen){ options.onopen(); }
		},0);
	}
	return socket;
}

var flowId;
function Save(){
	validXML(function(){
		$.ajax({
			url : 'spider/save',
			type : 'post',
			data : {
				id : getQueryString('id') || flowId,
				xml : editor.getXML(),
				name : editor.graph.getModel().getRoot().data.get('spiderName') || '未定义名称',
			},
			success : function(id) {
				flowId = id;
				layui.layer.msg('保存成功', {
					time : 800
				}, function() {
					// location.href = "spiderList.html";
				})
			}
		})
	});
}

function allowDrop(ev){
	ev.preventDefault();
}

function drag(ev){
	ev.dataTransfer.setData("moverTarget", ev.target.id);
}

function drop(ev){
	var moverTargetId = ev.dataTransfer.getData("moverTarget");
	$(ev.target).parents(".draggable").before($("#" + moverTargetId));
	ev.preventDefault();
	serializeForm();
}
