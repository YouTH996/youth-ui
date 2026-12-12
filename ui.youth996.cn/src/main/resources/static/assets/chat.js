(function () {
  'use strict';

  var TOKEN_KEY = 'youth-ui-chat-token-v2';
  var ROOM_KEY = 'youth-ui-chat-room';
  var PAGE_SIZE = 30;
  var RECALL_WINDOW = 2 * 60 * 1000;
  var EMOJIS = [
    '😀', '😄', '😁', '😆', '😅', '😂', '🙂', '😉',
    '😊', '😍', '😘', '😎', '🤔', '🙃', '😴', '😭',
    '😤', '😡', '🥹', '🤯', '👍', '👎', '👏', '🙏',
    '💪', '🤝', '👌', '✌️', '🎉', '🔥', '💡', '⭐',
    '❤️', '💙', '💚', '💛', '🧡', '💜', '🚗', '🎵',
    '🗺️', '📱', '💻', '⚡', '🌙', '☀️', '🌧️', '☕'
  ];

  var http = axios.create({
    baseURL: '/api/chat',
    timeout: 15000
  });

  http.interceptors.request.use(function (config) {
    var token = localStorage.getItem(TOKEN_KEY);
    if (token) {
      config.headers['X-Chat-Token'] = token;
    }
    return config;
  });

  Vue.component('chat-avatar', {
    props: {
      name: { type: String, default: '' },
      color: { type: String, default: '#43e6ff' },
      url: { type: String, default: '' },
      cls: { type: String, default: 'mini-avatar' }
    },
    computed: {
      initial: function () {
        return this.name ? this.name.slice(0, 1) : '?';
      }
    },
    render: function (h) {
      var children = this.url
        ? [h('img', { class: 'avatar-img', attrs: { src: this.url, alt: '', referrerpolicy: 'no-referrer' } })]
        : [this.initial];
      return h('span', { class: this.cls, style: { background: this.color } }, children);
    }
  });

  new Vue({
    el: '#app',
    data: {
      siteName: '轻语桌面',
      booting: true,
      banned: false,
      banMessage: '',
      token: '',
      me: null,
      ws: null,
      wsState: 'offline',
      wsPath: '/ws/chat',
      wsUrl: '',
      reconnectDelay: 1000,
      reconnectAttempts: 0,
      reconnectTimer: null,
      manualClose: false,
      hasConnectedOnce: false,
      rooms: [],
      activeRoomId: null,
      messages: [],
      onlineMembers: [],
      unread: {},
      hasMore: false,
      loadingMessages: false,
      loadingOlder: false,
      draft: '',
      emojiOpen: false,
      emojis: EMOJIS,
      mentionSuggestions: [],
      mentionIndex: 0,
      mentionTimer: null,
      mentionRequestId: 0,
      remoteMentionUsers: [],
      pickedMentions: [],
      replyTo: null,
      msgMenu: { open: false, x: 0, y: 0, message: null },
      longPressTimer: null,
      suppressClickUntil: 0,
      typingLabel: '',
      typingTimer: null,
      lastTypingAt: 0,
      uploading: false,
      uploadingFile: false,
      sending: false,
      newMessageHint: 0,
      stickToBottom: true,
      memberOpen: false,
      lightbox: '',
      wechat: { enabled: false, qqEnabled: false, guestEnabled: false, ready: false, error: '', redirecting: false, qqRedirecting: false },
      roomModal: { open: false, name: '', description: '', announcement: '', error: '', saving: false },
      nicknameModal: { open: false, value: '', avatarUrl: '', error: '', saving: false, avatarLoading: false },
      stageSize: 220,
      crop: {
        open: false,
        src: '',
        naturalW: 0,
        naturalH: 0,
        zoom: 1,
        scale: 0,
        x: 0,
        y: 0,
        dragging: false,
        startX: 0,
        startY: 0,
        originX: 0,
        originY: 0
      },
      toast: { message: '' },
      toastTimer: null,
      nowTick: Date.now(),
      nowTimer: null,
      mobileTopHidden: false,
      lastScrollTop: 0,
      suppressHideUntil: 0
    },
    computed: {
      isOnline: function () {
        return this.wsState === 'online';
      },
      wsLabel: function () {
        var labels = { online: '实时连接', connecting: '连接中…', offline: '已断开' };
        return labels[this.wsState] || '已断开';
      },
      activeRoom: function () {
        var id = this.activeRoomId;
        return this.rooms.filter(function (room) {
          return room.id === id;
        })[0] || null;
      },
      canSend: function () {
        return this.isOnline && this.draft.trim().length > 0;
      },
      totalUnread: function () {
        var total = 0;
        var unread = this.unread;
        Object.keys(unread).forEach(function (key) {
          total += unread[key] || 0;
        });
        return total;
      },
      cropImageStyle: function () {
        var crop = this.crop;
        if (!crop.open || !crop.scale) {
          return {};
        }
        return {
          width: (crop.naturalW * crop.scale) + 'px',
          height: (crop.naturalH * crop.scale) + 'px',
          left: crop.x + 'px',
          top: crop.y + 'px'
        };
      }
    },
    watch: {
      totalUnread: function (value) {
        this.updateTitle(value);
      },
      siteName: function () {
        this.updateTitle(this.totalUnread);
      }
    },
    methods: {
      initial: function (name) {
        return name ? name.slice(0, 1) : '?';
      },
      messageFrom: function (error, fallback) {
        if (error && error.response && error.response.data && error.response.data.message) {
          return error.response.data.message;
        }
        return fallback;
      },
      showToast: function (message) {
        this.toast = { message: message };
        clearTimeout(this.toastTimer);
        var vm = this;
        this.toastTimer = setTimeout(function () {
          vm.toast = { message: '' };
        }, 3200);
      },
      toastError: function (error, fallback) {
        this.showToast(this.messageFrom(error, fallback));
      },
      updateTitle: function (unread) {
        var base = '群聊 · ' + this.siteName;
        document.title = unread > 0 ? '(' + (unread > 99 ? '99+' : unread) + ') ' + base : base;
      },
      escapeHtml: function (text) {
        return String(text || '')
          .replace(/&/g, '&amp;')
          .replace(/</g, '&lt;')
          .replace(/>/g, '&gt;')
          .replace(/"/g, '&quot;')
          .replace(/'/g, '&#39;');
      },
      escapeRegExp: function (text) {
        return String(text || '').replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
      },
      tagStyle: function (tag) {
        var text = String(tag || '');
        var hue = 0;
        for (var i = 0; i < text.length; i++) {
          hue = (hue * 31 + text.charCodeAt(i)) % 360;
        }
        return {
          color: 'hsl(' + hue + ', 85%, 74%)',
          borderColor: 'hsla(' + hue + ', 85%, 62%, .42)',
          background: 'hsla(' + hue + ', 85%, 62%, .14)'
        };
      },
      renderText: function (message) {
        if (message.recalled) {
          return '';
        }
        var html = this.escapeHtml(message.content);
        var vm = this;
        var names = (message.mentions || []).filter(Boolean).slice().sort(function (a, b) {
          return b.length - a.length;
        });
        if (names.length) {
          var pattern = names.map(function (name) {
            return vm.escapeRegExp(vm.escapeHtml(name));
          }).join('|');
          html = html.replace(new RegExp('@(' + pattern + ')', 'g'), '<span class="mention">@$1</span>');
        }
        return html.replace(/\n/g, '<br>');
      },
      mentionsMe: function (message) {
        if (!this.me || !message || message.userId === this.me.id) {
          return false;
        }
        if (message.mentionIds && message.mentionIds.length) {
          return message.mentionIds.indexOf(this.me.id) !== -1;
        }
        return !!(message.mentions && message.mentions.indexOf(this.me.nickname) !== -1);
      },
      canRecall: function (message) {
        if (!this.me || message.userId !== this.me.id || message.recalled) {
          return false;
        }
        return this.nowTick - new Date(message.createdAt).getTime() <= RECALL_WINDOW;
      },
      formatTime: function (iso) {
        var date = new Date(iso);
        if (isNaN(date.getTime())) {
          return '';
        }
        return String(date.getHours()).padStart(2, '0') + ':' + String(date.getMinutes()).padStart(2, '0');
      },
      dateLabel: function (iso) {
        var date = new Date(iso);
        if (isNaN(date.getTime())) {
          return '';
        }
        var now = new Date();
        var today = new Date(now.getFullYear(), now.getMonth(), now.getDate());
        var target = new Date(date.getFullYear(), date.getMonth(), date.getDate());
        var diff = Math.round((today - target) / 86400000);
        if (diff === 0) {
          return '今天';
        }
        if (diff === 1) {
          return '昨天';
        }
        if (date.getFullYear() === now.getFullYear()) {
          return (date.getMonth() + 1) + ' 月 ' + date.getDate() + ' 日';
        }
        return date.getFullYear() + ' 年 ' + (date.getMonth() + 1) + ' 月 ' + date.getDate() + ' 日';
      },
      showDateDivider: function (index) {
        if (index === 0) {
          return true;
        }
        var prev = new Date(this.messages[index - 1].createdAt);
        var curr = new Date(this.messages[index].createdAt);
        return prev.toDateString() !== curr.toDateString();
      },
      roomPreview: function (room) {
        if (room.lastMessage) {
          var prefix = room.lastMessageNickname ? room.lastMessageNickname + '：' : '';
          return prefix + room.lastMessage;
        }
        return room.description || '还没有消息';
      },
      previewOf: function (message) {
        if (message.recalled) {
          return '消息已撤回';
        }
        if (message.contentType === 'IMAGE') {
          return '[图片]';
        }
        var text = String(message.content || '').replace(/\s+/g, ' ').trim();
        return text.length > 40 ? text.slice(0, 40) + '…' : text;
      },
      loadSiteSettings: function () {
        var vm = this;
        axios.get('/api/site', { timeout: 6000 }).then(function (response) {
          var settings = (response.data && response.data.settings) || {};
          if (settings.siteName) {
            vm.siteName = settings.siteName;
          }
        }).catch(function () {
          // 官网信息加载失败不影响群聊
        });
      },
      init: function () {
        var vm = this;
        this.loadSiteSettings();
        document.addEventListener('keydown', this.handleGlobalKey);
        this.nowTimer = setInterval(function () {
          vm.nowTick = Date.now();
        }, 20000);

        var params = new URLSearchParams(window.location.search);
        var ticket = params.get('wechatTicket');
        var wechatError = params.get('wechatError');
        var qqTicket = params.get('qqTicket');
        var qqError = params.get('qqError');
        if (ticket || wechatError || qqTicket || qqError) {
          this.stripWechatQuery();
        }
        this.wechat.error = wechatError || qqError || '';

        Promise.all([vm.loadWechatStatus(), vm.loadChatConfig()]).then(function () {
          if (ticket) {
            vm.exchangeWechatTicket(ticket);
            return;
          }
          if (qqTicket) {
            vm.exchangeQqTicket(qqTicket);
            return;
          }
          var token = localStorage.getItem(TOKEN_KEY);
          if (token) {
            vm.restoreSession(token);
            return;
          }
          if (!vm.wechat.enabled && !vm.wechat.qqEnabled && vm.wechat.guestEnabled) {
            vm.guestLogin();
            return;
          }
          vm.booting = false;
        });
      },
      stripWechatQuery: function () {
        if (!window.history || !window.history.replaceState) {
          return;
        }
        try {
          window.history.replaceState({}, document.title, window.location.pathname);
        } catch (error) {
          // 个别浏览器限制 replaceState 时保留原始地址即可
        }
      },
      loadWechatStatus: function () {
        var vm = this;
        return http.get('/wechat/status', { timeout: 6000 }).then(function (response) {
          vm.wechat.enabled = !!(response.data && response.data.enabled);
          vm.wechat.qqEnabled = !!(response.data && response.data.qqEnabled);
          vm.wechat.guestEnabled = !!(response.data && response.data.guestEnabled);
          vm.wechat.ready = true;
        }).catch(function () {
          vm.wechat.enabled = false;
          vm.wechat.qqEnabled = false;
          vm.wechat.guestEnabled = false;
          vm.wechat.ready = true;
          if (!vm.wechat.error) {
            vm.wechat.error = '登录方式获取失败，请刷新重试';
          }
        });
      },
      loadChatConfig: function () {
        var vm = this;
        return http.get('/config', { timeout: 6000 }).then(function (response) {
          var data = response.data || {};
          if (data.websocketPath) {
            vm.wsPath = data.websocketPath;
          }
          if (data.websocketUrl) {
            vm.wsUrl = data.websocketUrl;
          }
        }).catch(function () {
          // 配置获取失败时使用默认 WebSocket 路径
        });
      },
      restoreSession: function (token) {
        var vm = this;
        this.token = token;
        http.get('/me').then(function (response) {
          return response.data;
        }).then(function (user) {
          if (!user) {
            return;
          }
          if (vm.wechat.enabled && user.guest && !vm.wechat.guestEnabled) {
            localStorage.removeItem(TOKEN_KEY);
            vm.token = '';
            vm.booting = false;
            return;
          }
          vm.me = user;
          if (user.guest) {
            // 绑定设备指纹，浏览器本地存储被清空后仍能复用同一游客身份
            http.post('/guest/login').catch(function () {
              // 绑定失败不影响正常进入群聊
            });
          }
          return vm.enterChat().then(function () {
            vm.booting = false;
          });
        }).catch(function (error) {
          if (error && error.response && error.response.status === 403) {
            vm.banned = true;
            vm.banMessage = vm.messageFrom(error, '账号已被封禁');
            vm.manualClose = true;
            vm.booting = false;
            return;
          }
          localStorage.removeItem(TOKEN_KEY);
          vm.token = '';
          if (vm.wechat.guestEnabled) {
            vm.guestLogin();
          } else {
            vm.booting = false;
          }
        });
      },
      guestLogin: async function () {
        this.booting = true;
        this.wechat.error = '';
        try {
          var response = await http.post('/guest/login');
          this.token = response.data.token;
          this.me = response.data.user;
          localStorage.setItem(TOKEN_KEY, this.token);
          await this.enterChat();
        } catch (error) {
          if (error && error.response && error.response.status === 403) {
            this.banned = true;
            this.banMessage = this.messageFrom(error, '账号已被封禁');
            this.manualClose = true;
            return;
          }
          this.wechat.error = this.messageFrom(error, '自动登录失败，请稍后重试');
        } finally {
          this.booting = false;
        }
      },
      exchangeWechatTicket: async function (ticket) {
        this.booting = true;
        try {
          var response = await http.post('/wechat/exchange', { ticket: ticket });
          this.token = response.data.token;
          this.me = response.data.user;
          localStorage.setItem(TOKEN_KEY, this.token);
          this.wechat.error = '';
          await this.enterChat();
        } catch (error) {
          if (error && error.response && error.response.status === 403) {
            this.token = '';
            this.banned = true;
            this.banMessage = this.messageFrom(error, '账号已被封禁');
            this.manualClose = true;
            return;
          }
          this.token = '';
          this.wechat.error = this.messageFrom(error, '微信登录已失效，请重新扫码');
        } finally {
          this.booting = false;
        }
      },
      exchangeQqTicket: async function (ticket) {
        this.booting = true;
        try {
          var response = await http.post('/qq/exchange', { ticket: ticket });
          this.token = response.data.token;
          this.me = response.data.user;
          localStorage.setItem(TOKEN_KEY, this.token);
          this.wechat.error = '';
          await this.enterChat();
        } catch (error) {
          if (error && error.response && error.response.status === 403) {
            this.token = '';
            this.banned = true;
            this.banMessage = this.messageFrom(error, '账号已被封禁');
            this.manualClose = true;
            return;
          }
          this.token = '';
          this.wechat.error = this.messageFrom(error, 'QQ 登录已失效，请重新登录');
        } finally {
          this.booting = false;
        }
      },
      qqLogin: function () {
        if (!this.wechat.qqEnabled || !this.wechat.ready || this.wechat.qqRedirecting) {
          return;
        }
        this.wechat.qqRedirecting = true;
        this.wechat.error = '';
        window.location.href = '/api/chat/qq/authorize';
      },
      wechatLogin: function () {
        if (!this.wechat.enabled || !this.wechat.ready || this.wechat.redirecting) {
          return;
        }
        this.wechat.redirecting = true;
        this.wechat.error = '';
        window.location.href = '/api/chat/wechat/authorize';
      },
      enterChat: async function () {
        await this.loadRooms();
        var saved = Number(localStorage.getItem(ROOM_KEY));
        var room = this.rooms.filter(function (item) {
          return item.id === saved;
        })[0] || this.rooms[0];
        if (room) {
          this.activeRoomId = room.id;
          localStorage.setItem(ROOM_KEY, String(room.id));
          await this.loadMessages();
        }
        this.connect();
      },
      loadRooms: async function () {
        try {
          var response = await http.get('/rooms');
          var previous = this.unread || {};
          var unread = {};
          var vm = this;
          (response.data || []).forEach(function (room) {
            if (previous[room.id]) {
              unread[room.id] = previous[room.id];
            }
          });
          this.rooms = response.data || [];
          this.unread = unread;
          if (this.activeRoomId && !this.rooms.some(function (room) {
            return room.id === vm.activeRoomId;
          })) {
            this.activeRoomId = null;
          }
        } catch (error) {
          this.toastError(error, '群组加载失败');
        }
      },
      switchRoom: function (room) {
        this.memberOpen = false;
        this.mobileTopHidden = false;
        this.lastScrollTop = 0;
        this.replyTo = null;
        this.closeMsgMenu();
        if (this.activeRoomId === room.id) {
          return;
        }
        this.activeRoomId = room.id;
        localStorage.setItem(ROOM_KEY, String(room.id));
        this.$set(this.unread, room.id, 0);
        this.messages = [];
        this.onlineMembers = [];
        this.hasMore = false;
        this.newMessageHint = 0;
        this.typingLabel = '';
        this.mentionSuggestions = [];
        this.mentionIndex = 0;
        this.pickedMentions = [];
        this.remoteMentionUsers = [];
        var vm = this;
        this.loadMessages().then(function () {
          if (vm.isOnline && vm.activeRoomId === room.id) {
            vm.sendWs({ type: 'JOIN', roomId: room.id }, true);
          }
        });
      },
      loadMessages: async function () {
        var roomId = this.activeRoomId;
        if (!roomId) {
          return;
        }
        this.loadingMessages = true;
        try {
          var response = await http.get('/rooms/' + roomId + '/messages', {
            params: { limit: PAGE_SIZE }
          });
          if (roomId !== this.activeRoomId) {
            return;
          }
          this.messages = response.data || [];
          this.hasMore = this.messages.length >= PAGE_SIZE;
          var vm = this;
          this.$nextTick(function () {
            vm.scrollToBottom(false);
          });
        } catch (error) {
          this.toastError(error, '消息加载失败');
        } finally {
          this.loadingMessages = false;
        }
      },
      loadOlder: async function () {
        if (!this.hasMore || this.loadingOlder || !this.messages.length) {
          return;
        }
        var roomId = this.activeRoomId;
        var firstId = this.messages[0].id;
        var scroller = this.$refs.scroll;
        var previousHeight = scroller ? scroller.scrollHeight : 0;
        var previousTop = scroller ? scroller.scrollTop : 0;
        this.loadingOlder = true;
        try {
          var response = await http.get('/rooms/' + roomId + '/messages', {
            params: { beforeId: firstId, limit: PAGE_SIZE }
          });
          if (roomId !== this.activeRoomId) {
            return;
          }
          var older = response.data || [];
          this.hasMore = older.length >= PAGE_SIZE;
          this.messages = older.concat(this.messages);
          this.$nextTick(function () {
            if (scroller) {
              scroller.scrollTop = scroller.scrollHeight - previousHeight + previousTop;
            }
          });
          this.suppressHideUntil = Date.now() + 500;
        } catch (error) {
          this.toastError(error, '更早的消息加载失败');
        } finally {
          this.loadingOlder = false;
        }
      },
      onScroll: function () {
        var scroller = this.$refs.scroll;
        if (!scroller) {
          return;
        }
        var top = scroller.scrollTop;
        var delta = top - this.lastScrollTop;
        this.lastScrollTop = top;
        var distance = scroller.scrollHeight - top - scroller.clientHeight;
        this.stickToBottom = distance < 120;
        if (this.stickToBottom) {
          this.newMessageHint = 0;
        }
        if (this.msgMenu.open) {
          this.closeMsgMenu();
        }
        // 收起/展开顶部会改变可视高度并触发滚动事件，这段窗口内只同步基线，避免来回抖动
        if (Date.now() < this.suppressHideUntil) {
          return;
        }
        if (window.innerWidth > 900) {
          this.setTopHidden(false);
          return;
        }
        if (top <= 12) {
          this.setTopHidden(false);
          return;
        }
        if (delta > 8) {
          this.setTopHidden(true);
        } else if (delta < -8) {
          this.setTopHidden(false);
        }
      },
      /**
       * 切换手机端顶部收纳：切换后进入短暂静默期，并把贴底滚动位置重新对齐，避免底部来回晃动。
       */
      setTopHidden: function (hidden) {
        if (this.mobileTopHidden === hidden) {
          return;
        }
        var scroller = this.$refs.scroll;
        var pinnedBottom = scroller
          ? (scroller.scrollHeight - scroller.scrollTop - scroller.clientHeight) < 48
          : false;
        this.mobileTopHidden = hidden;
        this.suppressHideUntil = Date.now() + 420;
        if (!scroller) {
          return;
        }
        var vm = this;
        this.$nextTick(function () {
          if (pinnedBottom) {
            scroller.scrollTop = scroller.scrollHeight;
          }
          vm.lastScrollTop = scroller.scrollTop;
        });
      },
      handleResize: function () {
        if (window.innerWidth > 900) {
          this.mobileTopHidden = false;
        }
      },
      scrollToBottom: function (animate) {
        var scroller = this.$refs.scroll;
        if (!scroller) {
          return;
        }
        this.suppressHideUntil = Date.now() + 500;
        if (animate && scroller.scrollTo) {
          scroller.scrollTo({ top: scroller.scrollHeight, behavior: 'smooth' });
        } else {
          scroller.scrollTop = scroller.scrollHeight;
        }
        this.newMessageHint = 0;
        this.stickToBottom = true;
      },
      onImageLoaded: function () {
        if (this.stickToBottom) {
          this.scrollToBottom(false);
        }
      },
      resetInputHeight: function () {
        var input = this.$refs.input;
        if (!input) {
          return;
        }
        input.style.height = 'auto';
        input.style.height = Math.min(input.scrollHeight, 120) + 'px';
      },
      onDraftInput: function () {
        var vm = this;
        this.$nextTick(function () {
          vm.resetInputHeight();
        });
        this.updateMentionQuery();
        if (!this.draft) {
          return;
        }
        var now = Date.now();
        if (now - this.lastTypingAt > 1800) {
          this.lastTypingAt = now;
          if (this.activeRoomId) {
            this.sendWs({ type: 'TYPING', roomId: this.activeRoomId }, true);
          }
        }
      },
      onKeydown: function (event) {
        if (event.key === 'Escape') {
          this.emojiOpen = false;
          this.mentionSuggestions = [];
          this.mentionIndex = 0;
          return;
        }
        if (this.mentionSuggestions.length) {
          if (event.key === 'ArrowDown') {
            event.preventDefault();
            this.mentionIndex = (this.mentionIndex + 1) % this.mentionSuggestions.length;
            return;
          }
          if (event.key === 'ArrowUp') {
            event.preventDefault();
            this.mentionIndex = (this.mentionIndex - 1 + this.mentionSuggestions.length) % this.mentionSuggestions.length;
            return;
          }
          if (event.key === 'Enter' || event.key === 'Tab') {
            if (event.isComposing || event.keyCode === 229) {
              return;
            }
            event.preventDefault();
            this.applyMention(this.mentionSuggestions[this.mentionIndex] || this.mentionSuggestions[0]);
            return;
          }
        }
        if (event.key === 'Enter' && !event.shiftKey) {
          if (event.isComposing || event.keyCode === 229) {
            return;
          }
          event.preventDefault();
          this.sendText();
        }
      },
      updateMentionQuery: function () {
        var input = this.$refs.input;
        if (!input || !this.me || !this.activeRoomId) {
          this.mentionSuggestions = [];
          return;
        }
        var position = input.selectionStart || 0;
        var before = this.draft.slice(0, position);
        var match = before.match(/@([^\s@]{0,20})$/);
        if (!match) {
          this.mentionSuggestions = [];
          this.mentionIndex = 0;
          return;
        }
        var query = match[1];
        this.mergeMentionCandidates(query);
        this.scheduleMentionSearch(query);
      },
      mergeMentionCandidates: function (query) {
        var self = this.me;
        var lowered = String(query || '').toLowerCase();
        var seen = {};
        var candidates = [];
        var push = function (member) {
          if (!member || !self || member.id === self.id || seen[member.id]) {
            return;
          }
          seen[member.id] = true;
          candidates.push(member);
        };
        this.onlineMembers.forEach(push);
        this.remoteMentionUsers.forEach(push);
        this.mentionSuggestions = candidates.filter(function (member) {
          return !lowered || String(member.nickname || '').toLowerCase().indexOf(lowered) !== -1;
        }).slice(0, 8);
        if (this.mentionIndex >= this.mentionSuggestions.length) {
          this.mentionIndex = 0;
        }
      },
      scheduleMentionSearch: function (query) {
        var vm = this;
        clearTimeout(this.mentionTimer);
        this.mentionTimer = setTimeout(function () {
          var requestId = ++vm.mentionRequestId;
          http.get('/users', { params: { keyword: query || '' }, timeout: 6000 }).then(function (response) {
            if (requestId !== vm.mentionRequestId) {
              return;
            }
            vm.remoteMentionUsers = response.data || [];
            vm.mergeMentionCandidates(query);
          }).catch(function () {
            // 候选用户搜索失败时仅使用在线成员
          });
        }, 220);
      },
      applyMention: function (member) {
        if (!member) {
          return;
        }
        var input = this.$refs.input;
        var position = input ? (input.selectionStart || this.draft.length) : this.draft.length;
        var before = this.draft.slice(0, position);
        var after = this.draft.slice(position);
        var replaced = before.replace(/@([^\s@]{0,20})$/, '@' + member.nickname + ' ');
        this.draft = replaced + after;
        var exists = this.pickedMentions.some(function (item) {
          return item.id === member.id;
        });
        if (!exists) {
          this.pickedMentions.push({ id: member.id, nickname: member.nickname });
        }
        this.mentionSuggestions = [];
        this.mentionIndex = 0;
        var vm = this;
        this.$nextTick(function () {
          if (!input) {
            return;
          }
          input.focus();
          input.setSelectionRange(replaced.length, replaced.length);
          vm.resetInputHeight();
        });
      },
      insertEmoji: function (emoji) {
        var input = this.$refs.input;
        if (!input) {
          this.draft += emoji;
          return;
        }
        var start = input.selectionStart || 0;
        var end = input.selectionEnd || start;
        this.draft = this.draft.slice(0, start) + emoji + this.draft.slice(end);
        var vm = this;
        this.$nextTick(function () {
          input.focus();
          var position = start + emoji.length;
          input.setSelectionRange(position, position);
          vm.resetInputHeight();
        });
      },
      openMsgMenu: function (event, message) {
        if (!message) {
          return;
        }
        var width = 150;
        var height = 196;
        this.msgMenu = {
          open: true,
          x: Math.max(8, Math.min(event.clientX || 0, window.innerWidth - width - 8)),
          y: Math.max(8, Math.min(event.clientY || 0, window.innerHeight - height - 8)),
          message: message
        };
      },
      closeMsgMenu: function () {
        this.msgMenu.open = false;
      },
      openMsgMenuFromButton: function (event, message) {
        var rect = event.currentTarget.getBoundingClientRect();
        this.openMsgMenu({ clientX: rect.left + rect.width / 2, clientY: rect.bottom + 6 }, message);
      },
      onImageTap: function (url) {
        if (Date.now() < this.suppressClickUntil) {
          return;
        }
        this.openLightbox(url);
      },
      startLongPress: function (event, message) {
        this.cancelLongPress();
        var touch = event.touches && event.touches[0];
        if (!touch) {
          return;
        }
        var vm = this;
        var point = { clientX: touch.clientX, clientY: touch.clientY };
        this.longPressTimer = setTimeout(function () {
          vm.longPressTimer = null;
          vm.suppressClickUntil = Date.now() + 700;
          vm.openMsgMenu(point, message);
        }, 480);
      },
      cancelLongPress: function () {
        if (this.longPressTimer) {
          clearTimeout(this.longPressTimer);
          this.longPressTimer = null;
        }
      },
      menuRecall: function () {
        var message = this.msgMenu.message;
        this.closeMsgMenu();
        if (message) {
          this.recall(message);
        }
      },
      menuMention: function () {
        var message = this.msgMenu.message;
        this.closeMsgMenu();
        if (!message) {
          return;
        }
        if (!this.me || message.userId === this.me.id) {
          this.showToast('不能 @ 自己');
          return;
        }
        var gap = this.draft && !/\s$/.test(this.draft) ? ' ' : '';
        this.draft = this.draft + gap + '@' + message.nickname + ' ';
        var exists = this.pickedMentions.some(function (item) {
          return item.id === message.userId;
        });
        if (!exists) {
          this.pickedMentions.push({ id: message.userId, nickname: message.nickname });
        }
        this.mentionSuggestions = [];
        this.mentionIndex = 0;
        var vm = this;
        this.$nextTick(function () {
          var input = vm.$refs.input;
          if (input) {
            input.focus();
          }
          vm.resetInputHeight();
        });
      },
      menuReply: function () {
        var message = this.msgMenu.message;
        this.closeMsgMenu();
        if (!message) {
          return;
        }
        this.replyTo = {
          id: message.id,
          nickname: message.nickname,
          preview: this.messagePreview(message)
        };
        var vm = this;
        this.$nextTick(function () {
          var input = vm.$refs.input;
          if (input) {
            input.focus();
          }
        });
      },
      menuNudge: function () {
        var message = this.msgMenu.message;
        this.closeMsgMenu();
        if (!message || !this.me) {
          return;
        }
        if (message.userId === this.me.id) {
          this.showToast('不能拍自己');
          return;
        }
        if (!this.isOnline) {
          this.showToast('连接已断开，正在自动重连…');
          return;
        }
        this.sendWs({ type: 'NUDGE', roomId: this.activeRoomId, targetUserId: message.userId });
      },
      messagePreview: function (message) {
        if (!message) {
          return '';
        }
        if (message.recalled) {
          return '消息已撤回';
        }
        if (message.contentType === 'IMAGE') {
          return '[图片]';
        }
        if (message.contentType === 'FILE') {
          var payload = this.filePayload(message);
          return '[文件] ' + (payload && payload.name ? payload.name : '');
        }
        var text = (message.content || '').replace(/\s+/g, ' ').trim();
        return text.length > 40 ? text.slice(0, 40) + '…' : text;
      },
      scrollToMessage: function (messageId) {
        var rows = this.$el.querySelectorAll('[data-message-id]');
        for (var i = 0; i < rows.length; i++) {
          if (rows[i].getAttribute('data-message-id') === String(messageId)) {
            var row = rows[i];
            row.scrollIntoView({ block: 'center', behavior: 'smooth' });
            row.classList.add('msg-flash');
            setTimeout(function () {
              row.classList.remove('msg-flash');
            }, 1600);
            return;
          }
        }
        this.showToast('原消息已不在当前消息列表');
      },
      handleNudge: function (data) {
        if (!data) {
          return;
        }
        var mine = this.me && this.me.id;
        var text;
        if (data.toUserId === mine) {
          text = data.fromNickname + ' 拍了拍你';
        } else if (data.fromUserId === mine) {
          text = '你拍了拍 ' + data.toNickname;
        } else {
          text = data.fromNickname + ' 拍了拍 ' + data.toNickname;
        }
        this.showToast(text);
      },
      sendText: function () {
        var text = this.draft.trim();
        if (!text || this.sending) {
          return;
        }
        if (!this.isOnline) {
          this.showToast('连接已断开，正在自动重连…');
          return;
        }
        this.sending = true;
        var mentionIds = this.pickedMentions.filter(function (item) {
          return text.indexOf('@' + item.nickname) !== -1;
        }).map(function (item) {
          return item.id;
        });
        var sent = this.sendWs({
          type: 'SEND_MESSAGE',
          roomId: this.activeRoomId,
          contentType: 'TEXT',
          content: text,
          mentionIds: mentionIds,
          quoteId: this.replyTo ? this.replyTo.id : null
        }, true);
        if (sent) {
          this.replyTo = null;
          this.draft = '';
          this.emojiOpen = false;
          this.mentionSuggestions = [];
          this.mentionIndex = 0;
          this.pickedMentions = [];
          this.remoteMentionUsers = [];
          var vm = this;
          this.$nextTick(function () {
            vm.resetInputHeight();
          });
        } else {
          this.showToast('发送失败，连接已断开');
        }
        this.sending = false;
      },
      recall: function (message) {
        this.sendWs({ type: 'RECALL', messageId: message.id });
      },
      onFileChange: async function (event) {
        var file = event.target.files && event.target.files[0];
        event.target.value = '';
        if (!file) {
          return;
        }
        var allowed = ['image/jpeg', 'image/png', 'image/gif', 'image/webp'];
        if (allowed.indexOf(file.type) === -1) {
          this.showToast('仅支持 JPG、PNG、GIF、WebP 图片');
          return;
        }
        if (file.size > 20 * 1024 * 1024) {
          this.showToast('图片大小不能超过 20MB');
          return;
        }
        if (!this.isOnline) {
          this.showToast('连接已断开，正在自动重连…');
          return;
        }
        this.uploading = true;
        try {
          var form = new FormData();
          form.append('file', file);
          var response = await http.post('/upload', form, { timeout: 600000 });
          this.sendWs({
            type: 'SEND_MESSAGE',
            roomId: this.activeRoomId,
            contentType: 'IMAGE',
            content: response.data.url
          }, true);
        } catch (error) {
          this.toastError(error, '图片上传失败');
        } finally {
          this.uploading = false;
        }
      },
      onFileUploadChange: async function (event) {
        var file = event.target.files && event.target.files[0];
        event.target.value = '';
        if (!file) {
          return;
        }
        if (file.size > 100 * 1024 * 1024) {
          this.showToast('文件大小不能超过 100MB');
          return;
        }
        if (!this.isOnline) {
          this.showToast('连接已断开，正在自动重连…');
          return;
        }
        this.uploadingFile = true;
        try {
          var form = new FormData();
          form.append('file', file);
          var response = await http.post('/upload/file', form, { timeout: 600000 });
          this.sendWs({
            type: 'SEND_MESSAGE',
            roomId: this.activeRoomId,
            contentType: 'FILE',
            content: JSON.stringify({
              url: response.data.url,
              name: file.name,
              size: file.size
            })
          }, true);
        } catch (error) {
          this.toastError(error, '文件上传失败');
        } finally {
          this.uploadingFile = false;
        }
      },
      filePayload: function (message) {
        if (!message || !message.content) {
          return { url: '', name: '文件', size: 0 };
        }
        try {
          var data = JSON.parse(message.content);
          var url = typeof data.url === 'string' && data.url.indexOf('/api/chat/files/') === 0 ? data.url : '';
          return {
            url: url,
            name: typeof data.name === 'string' && data.name ? data.name : '文件',
            size: Number(data.size) || 0
          };
        } catch (error) {
          return { url: '', name: '文件', size: 0 };
        }
      },
      fileHref: function (message) {
        var payload = this.filePayload(message);
        if (!payload.url) {
          return '#';
        }
        return payload.url + '?name=' + encodeURIComponent(payload.name);
      },
      fileExt: function (message) {
        var name = this.filePayload(message).name;
        var dot = name.lastIndexOf('.');
        return dot > 0 ? name.slice(dot + 1).slice(0, 4).toUpperCase() : 'FILE';
      },
      formatBytes: function (size) {
        if (!size || size < 0) {
          return '0 B';
        }
        if (size < 1024) {
          return size + ' B';
        }
        if (size < 1024 * 1024) {
          return (size / 1024).toFixed(1) + ' KB';
        }
        return (size / 1024 / 1024).toFixed(1) + ' MB';
      },
      openLightbox: function (url) {
        this.lightbox = url;
      },
      openNicknameModal: function () {
        if (!this.me) {
          return;
        }
        this.nicknameModal = { open: true, value: this.me.nickname, avatarUrl: '', error: '', saving: false, avatarLoading: false };
      },
      closeNicknameModal: function () {
        this.nicknameModal = { open: false, value: '', avatarUrl: '', error: '', saving: false, avatarLoading: false };
        this.resetCrop();
      },
      saveProfile: async function () {
        if (!this.me) {
          this.closeNicknameModal();
          return;
        }
        var nickname = (this.nicknameModal.value || '').trim();
        if (nickname.length < 2) {
          this.nicknameModal.error = '昵称至少 2 个字符';
          return;
        }
        if (nickname.length > 20) {
          this.nicknameModal.error = '昵称最多 20 个字符';
          return;
        }
        if (nickname === this.me.nickname && !this.crop.open) {
          this.closeNicknameModal();
          return;
        }
        this.nicknameModal.saving = true;
        this.nicknameModal.error = '';
        var previous = this.me.nickname;
        try {
          if (this.crop.open) {
            var blob = await this.buildAvatarBlob();
            if (!blob) {
              throw new Error('头像生成失败，请重新选择图片');
            }
            var form = new FormData();
            form.append('file', blob, 'avatar.jpg');
            var avatarResponse = await http.post('/avatar', form, { timeout: 60000 });
            this.me = avatarResponse.data;
            this.resetCrop();
          }
          if (nickname !== this.me.nickname) {
            var response = await http.post('/nickname', { nickname: nickname });
            this.me = response.data;
            this.rooms.forEach(function (room) {
              if (room.lastMessageNickname === previous) {
                room.lastMessageNickname = nickname;
              }
            });
          }
          this.closeNicknameModal();
          this.showToast('资料已更新');
        } catch (error) {
          this.nicknameModal.error = this.messageFrom(error, '资料保存失败');
        } finally {
          this.nicknameModal.saving = false;
        }
      },
      onAvatarFileChange: function (event) {
        var file = event.target.files && event.target.files[0];
        event.target.value = '';
        if (!file) {
          return;
        }
        if (file.size > 8 * 1024 * 1024) {
          this.nicknameModal.error = '头像图片不能超过 8MB';
          return;
        }
        var vm = this;
        var reader = new FileReader();
        reader.onload = function () {
          var image = new Image();
          image.onload = function () {
            var base = vm.stageSize / Math.max(1, Math.min(image.naturalWidth, image.naturalHeight));
            vm.cropImageEl = image;
            vm.crop = {
              open: true,
              src: reader.result,
              naturalW: image.naturalWidth,
              naturalH: image.naturalHeight,
              zoom: 1,
              scale: base,
              x: (vm.stageSize - image.naturalWidth * base) / 2,
              y: (vm.stageSize - image.naturalHeight * base) / 2,
              dragging: false,
              startX: 0,
              startY: 0,
              originX: 0,
              originY: 0
            };
            vm.clampCrop();
            vm.nicknameModal.error = '';
          };
          image.onerror = function () {
            vm.nicknameModal.error = '图片读取失败，请换一张图片';
          };
          image.src = reader.result;
        };
        reader.onerror = function () {
          vm.nicknameModal.error = '图片读取失败，请换一张图片';
        };
        reader.readAsDataURL(file);
      },
      resetCrop: function () {
        this.cropImageEl = null;
        this.crop = {
          open: false,
          src: '',
          naturalW: 0,
          naturalH: 0,
          zoom: 1,
          scale: 0,
          x: 0,
          y: 0,
          dragging: false,
          startX: 0,
          startY: 0,
          originX: 0,
          originY: 0
        };
      },
      clampCrop: function () {
        var crop = this.crop;
        if (!crop.open) {
          return;
        }
        var width = crop.naturalW * crop.scale;
        var height = crop.naturalH * crop.scale;
        crop.x = Math.min(0, Math.max(this.stageSize - width, crop.x));
        crop.y = Math.min(0, Math.max(this.stageSize - height, crop.y));
      },
      onCropZoom: function () {
        var crop = this.crop;
        if (!crop.open) {
          return;
        }
        var scale = (this.stageSize / Math.max(1, Math.min(crop.naturalW, crop.naturalH))) * crop.zoom;
        var ratio = crop.scale > 0 ? scale / crop.scale : 1;
        crop.x = this.stageSize / 2 - (this.stageSize / 2 - crop.x) * ratio;
        crop.y = this.stageSize / 2 - (this.stageSize / 2 - crop.y) * ratio;
        crop.scale = scale;
        this.clampCrop();
      },
      startCropDrag: function (event) {
        var crop = this.crop;
        if (!crop.open) {
          return;
        }
        crop.dragging = true;
        crop.startX = event.clientX;
        crop.startY = event.clientY;
        crop.originX = crop.x;
        crop.originY = crop.y;
        if (event.currentTarget && event.currentTarget.setPointerCapture) {
          event.currentTarget.setPointerCapture(event.pointerId);
        }
      },
      onCropDrag: function (event) {
        var crop = this.crop;
        if (!crop.open || !crop.dragging) {
          return;
        }
        crop.x = crop.originX + (event.clientX - crop.startX);
        crop.y = crop.originY + (event.clientY - crop.startY);
        this.clampCrop();
      },
      endCropDrag: function () {
        this.crop.dragging = false;
      },
      buildAvatarBlob: function () {
        var crop = this.crop;
        var image = this.cropImageEl;
        if (!crop.open || !image || !crop.scale) {
          return Promise.resolve(null);
        }
        var canvas = document.createElement('canvas');
        canvas.width = 100;
        canvas.height = 100;
        var context = canvas.getContext('2d');
        var sourceSize = this.stageSize / crop.scale;
        context.drawImage(image, -crop.x / crop.scale, -crop.y / crop.scale, sourceSize, sourceSize, 0, 0, 100, 100);
        return new Promise(function (resolve) {
          canvas.toBlob(function (blob) {
            resolve(blob);
          }, 'image/jpeg', 0.92);
        });
      },
      useNetworkAvatar: async function () {
        var url = (this.nicknameModal.avatarUrl || '').trim();
        if (!/^https?:\/\//i.test(url)) {
          this.nicknameModal.error = '请输入 http/https 开头的图片地址';
          return;
        }
        this.nicknameModal.avatarLoading = true;
        this.nicknameModal.error = '';
        try {
          var response = await http.post('/avatar/url', { url: url }, { timeout: 90000 });
          this.me = response.data;
          this.nicknameModal.avatarUrl = '';
          this.resetCrop();
          this.showToast('头像已更新');
        } catch (error) {
          this.nicknameModal.error = this.messageFrom(error, '网络头像获取失败');
        } finally {
          this.nicknameModal.avatarLoading = false;
        }
      },
      randomAvatar: async function () {
        if (this.nicknameModal.avatarLoading) {
          return;
        }
        this.nicknameModal.avatarLoading = true;
        this.nicknameModal.error = '';
        try {
          var response = await http.post('/avatar/random', null, { timeout: 90000 });
          this.me = response.data;
          this.resetCrop();
          this.showToast('已生成随机头像');
        } catch (error) {
          this.nicknameModal.error = this.messageFrom(error, '随机头像生成失败');
        } finally {
          this.nicknameModal.avatarLoading = false;
        }
      },
      removeAvatar: async function () {
        this.nicknameModal.saving = true;
        this.nicknameModal.error = '';
        try {
          await http.delete('/avatar');
          this.me = Object.assign({}, this.me, { avatarUrl: '' });
          this.showToast('已恢复默认头像');
        } catch (error) {
          this.nicknameModal.error = this.messageFrom(error, '头像重置失败');
        } finally {
          this.nicknameModal.saving = false;
        }
      },
      openRoomModal: function () {
        this.roomModal = {
          open: true,
          name: '',
          description: '',
          announcement: '',
          error: '',
          saving: false
        };
      },
      closeRoomModal: function () {
        this.roomModal = {
          open: false,
          name: '',
          description: '',
          announcement: '',
          error: '',
          saving: false
        };
      },
      createRoom: async function () {
        var name = (this.roomModal.name || '').trim();
        if (name.length < 2) {
          this.roomModal.error = '群组名称至少 2 个字符';
          return;
        }
        this.roomModal.saving = true;
        this.roomModal.error = '';
        try {
          var response = await http.post('/rooms', {
            name: name,
            description: this.roomModal.description,
            announcement: this.roomModal.announcement
          });
          var created = response.data;
          this.closeRoomModal();
          await this.loadRooms();
          var room = this.rooms.filter(function (item) {
            return item.id === created.id;
          })[0] || created;
          this.switchRoom(room);
          this.showToast('群组已创建');
        } catch (error) {
          this.roomModal.error = this.messageFrom(error, '群组创建失败');
        } finally {
          this.roomModal.saving = false;
        }
      },
      connect: function () {
        if (!this.token || this.manualClose || this.banned) {
          return;
        }
        if (this.ws && (this.ws.readyState === 0 || this.ws.readyState === 1)) {
          return;
        }
        this.wsState = 'connecting';
        var protocol = window.location.protocol === 'https:' ? 'wss://' : 'ws://';
        var base = this.wsUrl || (protocol + window.location.host + this.wsPath);
        var separator = base.indexOf('?') === -1 ? '?' : '&';
        var socket = new WebSocket(base + separator + 'token=' + encodeURIComponent(this.token));
        this.ws = socket;
        var vm = this;
        socket.onopen = function () {
          if (vm.ws !== socket) {
            return;
          }
          var reconnected = vm.hasConnectedOnce;
          vm.hasConnectedOnce = true;
          vm.wsState = 'online';
          vm.reconnectDelay = 1000;
          vm.reconnectAttempts = 0;
          if (vm.activeRoomId) {
            vm.sendWs({ type: 'JOIN', roomId: vm.activeRoomId }, true);
          }
          if (reconnected) {
            vm.syncRecentMessages();
          }
        };
        socket.onmessage = function (event) {
          vm.onSocketMessage(event);
        };
        socket.onclose = function () {
          if (vm.ws !== socket) {
            return;
          }
          vm.ws = null;
          vm.wsState = 'offline';
          vm.onlineMembers = [];
          vm.scheduleReconnect();
        };
        socket.onerror = function () {
          if (vm.ws === socket) {
            vm.wsState = 'offline';
          }
        };
      },
      scheduleReconnect: function () {
        if (this.manualClose || this.banned || !this.token || this.reconnectTimer) {
          return;
        }
        var vm = this;
        var delay = this.reconnectDelay;
        this.reconnectDelay = Math.min(Math.round(this.reconnectDelay * 1.6), 10000);
        this.reconnectAttempts += 1;
        this.reconnectTimer = setTimeout(function () {
          vm.reconnectTimer = null;
          vm.connect();
        }, delay);
        if (this.reconnectAttempts === 3) {
          http.get('/me').catch(function (error) {
            if (error && error.response && error.response.status === 401) {
              localStorage.removeItem(TOKEN_KEY);
              window.location.reload();
            }
          });
        }
      },
      sendWs: function (payload, silent) {
        if (this.ws && this.ws.readyState === 1) {
          this.ws.send(JSON.stringify(payload));
          return true;
        }
        if (!silent) {
          this.showToast('连接已断开，正在自动重连…');
        }
        return false;
      },
      syncRecentMessages: async function () {
        var roomId = this.activeRoomId;
        if (!roomId) {
          return;
        }
        try {
          var response = await http.get('/rooms/' + roomId + '/messages', {
            params: { limit: PAGE_SIZE }
          });
          if (roomId !== this.activeRoomId) {
            return;
          }
          var existing = {};
          this.messages.forEach(function (message) {
            existing[message.id] = true;
          });
          var added = (response.data || []).filter(function (message) {
            return !existing[message.id];
          });
          if (!added.length) {
            return;
          }
          this.messages = this.messages.concat(added).sort(function (a, b) {
            return a.id - b.id;
          });
          if (this.stickToBottom) {
            var vm = this;
            this.$nextTick(function () {
              vm.scrollToBottom(false);
            });
          } else {
            this.showToast('已同步 ' + added.length + ' 条断线期间的新消息');
          }
        } catch (error) {
          // 断线同步失败时保留现有消息，等待下一次重连
        }
      },
      onSocketMessage: function (event) {
        var data;
        try {
          data = JSON.parse(event.data);
        } catch (error) {
          return;
        }
        switch (data.type) {
          case 'CONNECTED':
            if (data.user) {
              this.me = data.user;
            }
            break;
          case 'MESSAGE':
            this.handleMessage(data.message);
            break;
          case 'MESSAGE_RECALLED':
            this.handleRecalled(data);
            break;
          case 'MESSAGE_DELETED':
            this.handleMessageDeleted(data);
            break;
          case 'BANNED':
            this.handleBanned(data.message);
            break;
          case 'ROOM_ACTIVITY':
            this.handleRoomActivity(data);
            break;
          case 'ROOM_STATE':
            this.handleRoomState(data);
            break;
          case 'ROOM_PRESENCE':
            this.handleRoomPresence(data);
            break;
          case 'USER_UPDATED':
            this.handleUserUpdated(data.user);
            break;
          case 'TYPING':
            this.handleTyping(data);
            break;
          case 'NUDGE':
            this.handleNudge(data);
            break;
          case 'ERROR':
            this.showToast(data.message || '操作失败');
            break;
          default:
            break;
        }
      },
      handleMessage: function (message) {
        if (!message || message.roomId !== this.activeRoomId) {
          return;
        }
        if (this.messages.some(function (item) {
          return item.id === message.id;
        })) {
          return;
        }
        this.messages.push(message);
        var room = this.rooms.filter(function (item) {
          return item.id === message.roomId;
        })[0];
        if (room) {
          room.lastMessage = this.previewOf(message);
          room.lastMessageNickname = message.nickname;
          room.lastMessageAt = message.createdAt;
          room.totalMessages = (room.totalMessages || 0) + 1;
        }
        if (this.stickToBottom) {
          var vm = this;
          this.$nextTick(function () {
            vm.scrollToBottom(false);
          });
        } else {
          this.newMessageHint += 1;
        }
        if (this.mentionsMe(message)) {
          this.showToast(message.nickname + ' 在群聊中 @ 了你');
        }
      },
      handleUserUpdated: function (user) {
        if (!user || user.id == null) {
          return;
        }
        if (this.me && this.me.id === user.id) {
          this.me = user;
        }
        this.onlineMembers = this.onlineMembers.map(function (member) {
          return member.id === user.id ? user : member;
        });
        this.messages.forEach(function (message) {
          if (message.userId === user.id) {
            message.tag = user.tag || '';
            message.nickname = user.nickname || message.nickname;
            message.avatarColor = user.avatarColor || message.avatarColor;
            message.avatarUrl = user.avatarUrl || '';
          }
        });
      },
      handleRecalled: function (data) {
        if (data.roomId !== this.activeRoomId) {
          return;
        }
        this.messages.forEach(function (message) {
          if (message.id === data.messageId) {
            message.recalled = true;
            message.content = '';
          }
        });
        this.showToast((data.nickname || '有人') + ' 撤回了一条消息');
      },
      handleMessageDeleted: function (data) {
        if (!data) {
          return;
        }
        if (data.roomId === this.activeRoomId) {
          this.messages = this.messages.filter(function (message) {
            return message.id !== data.messageId;
          });
        }
        this.loadRooms();
      },
      handleBanned: function (message) {
        this.banned = true;
        this.banMessage = message || '账号已被封禁';
        this.manualClose = true;
        clearTimeout(this.reconnectTimer);
        this.reconnectTimer = null;
        if (this.ws) {
          try {
            this.ws.close();
          } catch (error) {
            /* ignore */
          }
          this.ws = null;
        }
        this.wsState = 'offline';
      },
      handleRoomActivity: function (data) {
        var room = this.rooms.filter(function (item) {
          return item.id === data.roomId;
        })[0];
        if (!room) {
          return;
        }
        room.lastMessage = data.preview || '';
        room.lastMessageNickname = data.nickname || '';
        room.lastMessageAt = data.createdAt || '';
        var isMine = this.me && data.userId === this.me.id;
        var isRecall = data.preview === '消息已撤回';
        if (data.roomId !== this.activeRoomId && !isMine && !isRecall) {
          this.$set(this.unread, data.roomId, (this.unread[data.roomId] || 0) + 1);
        }
      },
      handleRoomState: function (data) {
        if (data.roomId !== this.activeRoomId) {
          return;
        }
        this.onlineMembers = data.members || [];
        var room = this.rooms.filter(function (item) {
          return item.id === data.roomId;
        })[0];
        if (room) {
          room.onlineCount = data.onlineCount || 0;
        }
      },
      handleRoomPresence: function (data) {
        var room = this.rooms.filter(function (item) {
          return item.id === data.roomId;
        })[0];
        if (room) {
          room.onlineCount = data.onlineCount || 0;
        }
      },
      handleTyping: function (data) {
        if (data.roomId !== this.activeRoomId || !this.me || data.userId === this.me.id) {
          return;
        }
        this.typingLabel = data.nickname + ' 正在输入…';
        clearTimeout(this.typingTimer);
        var vm = this;
        this.typingTimer = setTimeout(function () {
          vm.typingLabel = '';
        }, 2600);
      },
      logout: function () {
        var message = '退出后需要重新登录，确定继续吗？';
        if (!window.confirm(message)) {
          return;
        }
        this.manualClose = true;
        clearTimeout(this.reconnectTimer);
        this.reconnectTimer = null;
        if (this.ws) {
          this.ws.close();
          this.ws = null;
        }
        localStorage.removeItem(TOKEN_KEY);
        localStorage.removeItem(ROOM_KEY);
        this.token = '';
        this.me = null;
        this.rooms = [];
        this.messages = [];
        this.onlineMembers = [];
        this.unread = {};
        this.activeRoomId = null;
        this.wsState = 'offline';
        this.hasConnectedOnce = false;
        this.draft = '';
        this.memberOpen = false;
        this.wechat.error = '';
        this.wechat.redirecting = false;
        this.manualClose = false;
      },
      handleGlobalKey: function (event) {
        if (event.key === 'Escape') {
          this.emojiOpen = false;
          this.mentionSuggestions = [];
          this.lightbox = '';
          if (this.roomModal.open) {
            this.closeRoomModal();
          }
          if (this.nicknameModal.open) {
            this.closeNicknameModal();
          }
        }
      }
    },
    mounted: function () {
      window.addEventListener('resize', this.handleResize);
      this.init();
      var vm = this;
      // 手机端首次进入提示一次长按菜单
      if (window.matchMedia('(max-width: 900px)').matches
          && localStorage.getItem('youth-ui-chat-menu-hint') !== '1') {
        setTimeout(function () {
          if (vm.me && vm.activeRoomId) {
            vm.showToast('长按消息可 @、回复、拍一拍');
            localStorage.setItem('youth-ui-chat-menu-hint', '1');
          }
        }, 2600);
      }
    },
    beforeDestroy: function () {
      window.removeEventListener('resize', this.handleResize);
      this.manualClose = true;
      clearTimeout(this.reconnectTimer);
      clearTimeout(this.typingTimer);
      clearTimeout(this.toastTimer);
      clearInterval(this.nowTimer);
      document.removeEventListener('keydown', this.handleGlobalKey);
      if (this.ws) {
        this.ws.close();
      }
    }
  });
})();
