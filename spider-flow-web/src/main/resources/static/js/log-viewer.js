function LogViewer(options){
    options = options || {};
    this.element = options.element;
    this.maxLines = Math.max(1, options.maxLines || 10);
    this.onSearchFinish = options.onSearchFinish || function(){};
    this.bufferSize = this.maxLines * 10;
    this.logId = options.logId;
    this.taskId = options.taskId;
    this.url = options.url;
    this.buffer = [];
    this.displayIndex = -1;
    this.index = -1;
    this.loading = false;
    this.reversed = true;
    this.matchcase = true;
    this.initEvent();
    this.init(options.onLoad);
}
LogViewer.prototype.init = function(callback){
    var _this = this;
    _this.index = -1;
    this.lastSearch = null;
    this.autoLoad(callback);
}
LogViewer.prototype.autoLoad = function(callback){
    var _this = this;
    this.loadLines(this.maxLines,function(hasData){
        if(!hasData){
            if(callback){ callback(false); }
            return;
        }
        if(_this.reversed){
            _this.displayIndex = Math.max(0, _this.buffer.length - _this.maxLines);
        }else{
            _this.displayIndex = 0;
        }
        _this.render(_this.buffer.slice(_this.displayIndex,_this.displayIndex + _this.maxLines));
        callback&&callback(hasData);
    },false);
}
LogViewer.prototype.render = function(lines){
    if(lines.length == 0){
        return;
    }
    this.firstFrom = lines[0].from;
    this.firstTo = lines[0].to;
    this.lastFrom = lines[lines.length - 1].from;
    this.lastTo = lines[lines.length - 1].to;
    // 搜索方向决定高亮哪一行，日志内容始终作为文本插入
    var pattern;
    if(this.keywords){
        var query = this.regx ? this.keywords : this.keywords.replace(/[.*+?^$()|[\]\\]/g,'\\$&');
        try {
            pattern = new RegExp(query,this.matchcase ? 'g' : 'gi');
        } catch (ignored) {
            // 服务端支持的部分 Java 正则无法在浏览器中高亮
        }
    }
    var fragment = document.createDocumentFragment();
    var rows = lines.map(function(line){
        var row = document.createElement('div');
        row.className = 'log-row';
        row.textContent = line.text;
        fragment.appendChild(row);
        return row;
    });
    if(pattern){
        if(this.reversed){ rows.reverse(); }
        rows.some(function(row){
            var text = row.textContent;
            var offset = 0;
            for(var match of text.matchAll(pattern)){
                if(!match[0]){ continue; }
                if(!offset){ row.textContent = ''; }
                row.appendChild(document.createTextNode(text.slice(offset,match.index)));
                var highlight = document.createElement('em');
                highlight.className = 'search-finded';
                highlight.textContent = match[0];
                row.appendChild(highlight);
                offset = match.index + match[0].length;
            }
            if(offset){ row.appendChild(document.createTextNode(text.slice(offset))); }
            return offset > 0;
        });
    }
    this.element.empty().append(fragment);
}
LogViewer.prototype.search = function(reversed){
    if(reversed === undefined){
        reversed = this.reversed;
    }
    // 新条件从文件边界开始，切换方向时从上次命中行继续
    this.reversed = reversed;
    var query = JSON.stringify([this.keywords,this.matchcase,this.regx]);
    var previous = this.lastSearch;
    this.index = previous && previous.query === query ? (reversed ? previous.from : previous.to) : -1;
    var _this = this;
    this.autoLoad(function(hasData){
        if(hasData){
            _this.lastSearch = {
                query : query,
                from : reversed ? _this.lastFrom : _this.firstFrom,
                to : reversed ? _this.lastTo : _this.firstTo
            };
        }
        _this.onSearchFinish(hasData);
    });
}
LogViewer.prototype.initEvent = function(){
    var _this = this;
    function eventFunc(e){
        e.stopPropagation();
        _this.scroll((e.wheelDelta||e.detail) > 0,3);
        return false;
    }
    document.addEventListener('DOMMouseScroll',eventFunc,false);
    window.onmousewheel = document.onmousewheel = eventFunc;
    document.addEventListener('keydown', function (e) {
        e = e || event;
        var currKey = e.keyCode || e.which || e.charCode;
        if (currKey === 38 || currKey === 40) {
            if(_this.keywords){
                _this.search(currKey === 38);
            }else{
                _this.scroll(currKey === 38, 1);
            }
        }
        if (currKey === 33 || currKey === 34) {
            _this.scroll(currKey === 33, _this.maxLines);
        }
        if (currKey === 36 || currKey ===35){
            _this.reversed = currKey === 35;
           _this.init();
        }
    });
}
LogViewer.prototype.setOptions = function(key,value){
    var _this = this;
    if(key !== 'reversed' && _this[key] !== value){ this.lastSearch = null; }
    _this[key] = value;
}
LogViewer.prototype.scroll = function(reversed,count){
    var _this = this;
    _this.reversed = reversed;
    this.lastSearch = null;
    if(!this.buffer.length){ return; }
    if(reversed){
        if(this.displayIndex == 0){
            this.index = this.buffer[0].from;
            this.loadLines(this.bufferSize,function(hasData){
                if(hasData){
                    _this.displayIndex = Math.max(_this.buffer.length - _this.maxLines,0);
                }
            },false);
        }else{
            _this.displayIndex = Math.max(0,this.displayIndex - count);
        }
    }else{
        if(this.displayIndex + this.maxLines >= this.buffer.length){
            this.index = this.buffer[this.buffer.length - 1].to;
            this.loadLines(this.bufferSize,function(hasData){
                if(hasData){
                    _this.displayIndex = 0;
                }
            },false);
        }else{
            _this.displayIndex = Math.min(this.buffer.length - this.maxLines,this.displayIndex + count);
        }
    }
    this.render(this.buffer.slice(this.displayIndex,this.displayIndex + this.maxLines));

}
LogViewer.prototype.loadLines = function(count,callback,async){
    if(this.loading){
        return;
    }
    this.loading = true;
    var _this = this;
    $.ajax({
        url : this.url,
        async : async,
        type : 'post',
        data : {
            reversed : this.reversed,
            count : this.bufferSize,
            id : this.logId,
            taskId: this.taskId,
            index : _this.index,
            keywords : this.keywords,
            matchcase : this.matchcase,
            regx : this.regx
        },
        dataType : 'json',
        success : function(json){
            if(json && json.code < 0){
                layui.layer.msg(sf.escapeHtml(json.message));
                return;
            }
            var hasData = json&&json.data&&json.data.length > 0;
            if(hasData){
                _this.buffer = json.data;
            }
            callback && callback(hasData);
        },
        error : function(){
            layui.layer.msg('读取日志失败，请重试');
        },
        complete : function(){
            _this.loading = false;
        }
    })
}
