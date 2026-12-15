// 调试参数仅在当前编辑器生效，真实写入按次确认
var editorTools = (function(){
	var $ = layui.$, layer = layui.layer;
	var lastEditor, savedId, savedCell, rows = 10, pages = 2;
	var traces = Object.create(null);
	function defaults(){
		return {mode:'all', allowWrites:false, maxPages:pages, maxRows:rows};
	}
	function options(targeted){
		var cell = editor.getSelectedCell();
		if(targeted && (!cell.vertex || !/^(request|variable|extract|transform|branch|executeSql|output|function)$/.test(cell.data.get('shape')))){
			layer.msg('请先选中请求、数据处理、判断或输出节点');
			return;
		}
		var cached = targeted && savedCell === cell && savedId === String(cell.id) && socket && socket.readyState === 1;
		layer.open({
			type:1, title:targeted ? '节点调试' : '测试设置', area:[Math.min(440,window.innerWidth-20)+'px','auto'],
			content:'<div class="test-settings">' +
				(targeted ? '<strong></strong><select class="layui-input" aria-label="执行范围"><option value="until">执行到此节点并保留输入</option>' +
					'<option value="single">仅执行此节点</option><option value="from">从此节点继续执行</option></select>' +
					'<p class="cache-note"></p>' : '') +
				'<div class="test-limits"><label>每个分页最多页数<input class="layui-input" type="number" min="0" step="1" value="'+pages+'"></label>' +
				'<label>每个循环最多条数<input class="layui-input" type="number" min="0" step="1" value="'+rows+'"></label></div>' +
				'<p>填 0 沿用流程上限。测试和调试默认预览数据库、CSV 和文件写入，写入 SQL 的下游分支会跳过。网络请求及自定义函数仍会执行。</p>' +
				'<label class="test-write"><input type="checkbox"> 本次允许真实写入数据库和文件</label></div>',
			btn:targeted ? ['开始调试','取消'] : ['开始测试','仅保存上限','取消'],
			success:function(dialog){
				var panel = dialog.find('.test-settings');
				panel.find('strong').text((cell.value || '节点') + ' · ' + cell.id);
				panel.find('option:not(:first)').prop('disabled',!cached);
				if(cached){ panel.find('select').val('single'); }
				panel.find('.cache-note').text(cached ? '可复用上次输入和 Cookie。继续执行仅沿下游连线运行，不恢复外层循环与分页。' :
					'先执行到目标节点。关闭测试窗口后可修改配置，复用输入调试。连接空闲 10 分钟后释放。');
			},
			yes:function(i,dialog){
				if(!readLimits(dialog)){ return; }
				var settings = defaults();
				settings.allowWrites = dialog.find('input[type=checkbox]').prop('checked');
				if(targeted){
					settings.nodeId = String(cell.id);
					settings.mode = dialog.find('select').val();
				}
				if(settings.allowWrites && !window.confirm('本次测试会执行真实写入，是否继续？')){ return; }
				layer.close(i);
				runSpider(false,settings);
			},
			btn2:function(i,dialog){ if(!targeted && !readLimits(dialog)){ return false; } }
		});
		function readLimits(dialog){
			var limits = dialog.find('input[type=number]').map(function(){return this.valueAsNumber;}).get();
			if(limits.some(function(n){return !Number.isInteger(n) || n < 0 || n > 2147483647;})){
				layer.msg('请填写非负整数'); return false;
			}
			pages = limits[0]; rows = limits[1]; return true;
		}
	}
	function variables(){
		var selected = editor.getSelectedCell(), seen = Object.create(null), items = [], keys = Object.create(null);
		var active = lastEditor && document.contains(lastEditor.getWrapperElement()) ? lastEditor : null;
		function add(cell,name,type,value){
			if(!name || name === '…'){ return; }
			var key = cell.id + '/' + name;
			if(keys[key]){ return; }
			keys[key] = true;
			var out = traces[cell.id] && traces[cell.id].output;
			if(value === undefined && out && Object.prototype.hasOwnProperty.call(out,name)){ value = out[name]; }
			if(value !== undefined && !type){
				type = value === null ? 'null' : Array.isArray(value) ? 'List' : typeof value;
			}
			items.push({cell:cell,name:name,type:type || '动态',value:value});
		}
		function visit(cell){
			if(!cell || seen[cell.id]){ return; }
			seen[cell.id] = true;
			var d = cell.data && cell.data.object || {};
			if(cell !== selected){
				if(d.shape === 'request'){
					var response = d.responseName || 'resp';
					add(cell,response,'响应');
					['html','statusCode','json','url','title'].forEach(function(k){ add(cell,response+'.'+k,k==='statusCode'?'整数':k==='json'?'对象':'文本'); });
					add(cell,d.resultName || 'requestResult','对象');
				}else if(d.shape === 'variable' || d.shape === 'extract'){
					[].concat(d.shape === 'variable' ? d['variable-name'] || [] : d.resultName || 'items').forEach(function(k){ add(cell,k); });
				}else if(d.shape === 'executeSql' || d.shape === 'transform'){
					add(cell,d.resultName || (d.shape === 'executeSql' ? 'rs':'result'));
				}else if(d.shape === 'pagination'){
					['pageNumber','pageSize','pageCursor','paginationResult'].forEach(function(k){add(cell,k);});
				}else if(d.shape === 'branch'){ add(cell,'branchResult','List'); }
			}
			if(d.shape === 'loop' || d.loopCount){
				add(cell,d.loopItem || 'item'); add(cell,d.loopVariableName,'整数');
			}
			if(cell.edge){ visit(cell.source); }
			(cell.edges || []).forEach(function(edge){
				if(edge.target === cell && (!edge.data || edge.data.get('transmit-variable') !== '0')){ visit(edge.source); }
			});
		}
		visit(selected);
		var sample = traces[selected.id] && traces[selected.id].input;
		if(sample){
			Object.keys(sample).forEach(function(k){
				var found = items.find(function(item){return item.name === k;});
				if(found){
					found.value = sample[k];
					if(found.type === '动态'){ found.type = sample[k] === null ? 'null' : Array.isArray(sample[k]) ? 'List' : typeof sample[k]; }
				}else{ add(selected,k,null,sample[k]); }
			});
		}
		layer.open({type:1,shade:0,id:'variable-browser',offset:'rt',title:'可用变量',
			area:[Math.min(385,window.innerWidth-12)+'px',Math.min(530,window.innerHeight-24)+'px'],
			content:'<div class="variable-browser"><input class="layui-input" placeholder="搜索变量或来源节点"><p></p><div class="var-list"></div></div>',
			success:function(dialog,i){
				var panel = dialog.find('.variable-browser'), list = panel.find('.var-list');
				panel.find('p').text(active ? '点击变量插入表达式，点击来源定位节点。' : '点击变量复制表达式，聚焦表达式编辑框后可直接插入。');
				function render(){
					var q = panel.find('input').val().trim().toLowerCase();
					list.empty();
					items.forEach(function(item){
						var source = item.cell.global ? '全局变量' : (item.cell.value || '输入') + ' · ' + item.cell.id;
						if((item.name+' '+source).toLowerCase().indexOf(q)<0){return;}
						var row = $('<div class="var-row">').appendTo(list);
						$('<button type="button" class="var-name">').text(item.name).on('click',function(){
							var expression = '${'+item.name+'}';
							if(active && document.contains(active.getWrapperElement())){
								var pos = active.getCursor(), before = active.getRange({line:0,ch:0},pos);
								if(before.lastIndexOf('${') > before.lastIndexOf('}')){ expression = item.name; }
								active.replaceSelection(expression); layer.close(i); active.focus();
							}else{
								var ok = copyPlainText(expression);
								if(ok){ layer.msg('表达式已复制'); }else{ window.prompt('复制表达式',expression); }
							}
						}).appendTo(row);
						$('<small>').text(item.type).appendTo(row);
						$('<button type="button" class="var-source">').text(source).on('click',function(){
							if(item.cell.global){ layer.msg('全局变量在变量管理中配置'); return; }
							layer.close(i); editor.selectCell(item.cell); editor.graph.scrollCellToVisible(item.cell);
						}).appendTo(row);
						if(item.value !== undefined){
							$('<pre>').text(JSON.stringify(item.value,null,2)).appendTo(row);
						}
					});
					if(!list.children().length){list.text(q?'未找到匹配的变量':'请选择有上游输入的节点，或先执行一次测试。');}
				}
				panel.find('input').on('input',render); render();
				$.getJSON('variable/names',function(names){
					if(!Array.isArray(names)){ return; }
					names.forEach(function(name){ add({global:true,id:'global'}, name, '全局'); });
					render();
				});
			}
		});
	}
	$(document).on('click','.show-vars',variables).on('click','.show-node-test,.show-test-options',function(){
		if($('.btn-test').hasClass('disabled') || $('.layer-test').length){layer.msg('请先关闭当前测试窗口');return;}
		options($(this).hasClass('show-node-test'));
	});
	return {
		defaults:defaults, focus:function(cm){lastEditor=cm;},
		record:function(event){if(event.kind==='node'){traces[event.nodeId]=event;}},
		resetTrace:function(){ traces=Object.create(null); },
		finished:function(id){savedId=id; savedCell=id && editor.getModel().getCell(id);}, hasSnapshot:function(){return !!savedId;}
	};
})();
