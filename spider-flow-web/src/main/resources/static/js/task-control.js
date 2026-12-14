// 测试窗口和任务详情使用同一套操作，令牌只对应当前这一次暂停
function renderTaskControl(container, state, send){
	var $ = layui.$;
	var $container = $(container).empty();
	if(!state){ return; }
	function button(text,action){
		$('<button type="button" class="layui-btn layui-btn-primary layui-btn-sm">').text(text)
			.attr('data-action',action).appendTo($container).on('click',function(){
				var token = state.token;
				function submit(){
					$container.find('button').prop('disabled',true);
					send(action,token);
				}
				if(action == 'skip' || action == 'retry'){
					var message = action == 'skip' ? '跳过当前记录及其后续处理？' : '从当前节点重新执行。涉及写入时，请先确认上次操作是否已经生效。';
					layui.layer.confirm(message,function(index){
						layui.layer.close(index);
						submit();
					});
				}else{
					submit();
				}
			});
	}
	if(state.status == 'error'){
		button('重试','retry');
		button('跳过','skip');
	}else if(state.status == 'paused'){
		button('继续','continue');
	}else if(state.status == 'running'){
		button('暂停','pause');
	}
}

function taskStateText(state){
	if(!state){ return ''; }
	if(state.status == 'error'){
		var position = [];
		if(state.page != null){ position.push('第' + state.page + '页'); }
		if(state.row != null){ position.push('第' + state.row + '条'); }
		position.push(state.nodeName || state.nodeId);
		return '异常暂停 · ' + position.join(' · ');
	}
	return {running:'运行中', paused:'已暂停', stopping:'正在停止'}[state.status] || '';
}
