#!/bin/bash
# ============================================================
# SambaSyncTool Android 开发环境安装脚本
# 适用于: Ubuntu 24.04 (WSL2)
# 功能: 安装 JDK 17 + Android SDK + 环境变量配置
# ============================================================

set -e

RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
NC='\033[0m'

info()  { echo -e "${GREEN}[INFO]${NC} $1"; }
warn()  { echo -e "${YELLOW}[WARN]${NC} $1"; }
error() { echo -e "${RED}[ERROR]${NC} $1"; exit 1; }

# ============================================================
# 1. 安装 JDK 17
# ============================================================
install_jdk() {
    if java -version &>/dev/null; then
        JAVA_VER=$(java -version 2>&1 | head -1 | grep -oP '1[78]' || true)
        if [[ "$JAVA_VER" == "17" ]]; then
            info "JDK 17 已安装，跳过"
            return
        fi
        warn "当前 Java 版本不是 17，将继续安装 JDK 17"
    fi

    info "安装 JDK 17 ..."
    sudo apt-get update -qq
    sudo apt-get install -y -qq openjdk-17-jdk unzip wget
    info "JDK 17 安装完成: $(java -version 2>&1 | head -1)"
}

# ============================================================
# 2. 安装 Android SDK
# ============================================================
install_android_sdk() {
    local SDK_DIR="$HOME/Android/Sdk"

    if [[ -d "$SDK_DIR/cmdline-tools/latest" ]] && [[ -f "$SDK_DIR/cmdline-tools/latest/bin/sdkmanager" ]]; then
        info "Android SDK Command-line Tools 已存在，跳过下载"
    else
        info "下载 Android SDK Command-line Tools ..."
        mkdir -p "$SDK_DIR/cmdline-tools"
        cd "$SDK_DIR/cmdline-tools"

        local CMDLINE_TOOLS_URL="https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip"
        wget -q --show-progress "$CMDLINE_TOOLS_URL" -O cmdline-tools.zip
        unzip -q cmdline-tools.zip
        mv cmdline-tools latest
        rm cmdline-tools.zip
        info "Android SDK Command-line Tools 下载完成"
    fi
}

# ============================================================
# 3. 安装 SDK 组件
# ============================================================
install_sdk_components() {
    local SDK_DIR="$HOME/Android/Sdk"
    local SDKMANAGER="$SDK_DIR/cmdline-tools/latest/bin/sdkmanager"

    if [[ ! -f "$SDKMANAGER" ]]; then
        error "sdkmanager 不存在: $SDKMANAGER"
    fi

    # 检查是否已安装 platform 34
    if [[ -d "$SDK_DIR/platforms/android-34" ]]; then
        info "Android SDK Platform 34 已安装，跳过"
    else
        info "安装 Android SDK 组件 (platform-tools, platforms;android-34, build-tools;34.0.0) ..."
        yes | "$SDKMANAGER" --licenses 2>/dev/null || true
        "$SDKMANAGER" "platform-tools" "platforms;android-34" "build-tools;34.0.0"
        info "SDK 组件安装完成"
    fi
}

# ============================================================
# 4. 配置环境变量
# ============================================================
configure_env() {
    local SDK_DIR="$HOME/Android/Sdk"
    local BASHRC="$HOME/.bashrc"
    local NEED_SOURCE=false

    # JAVA_HOME
    local JAVA_HOME_PATH=$(dirname $(dirname $(readlink -f $(which java) 2>/dev/null || echo "/usr/lib/jvm/java-17-openjdk-amd64/bin/java")))

    if ! grep -q "JAVA_HOME" "$BASHRC" 2>/dev/null; then
        info "配置 JAVA_HOME 环境变量 ..."
        echo "" >> "$BASHRC"
        echo "# Android Development Environment" >> "$BASHRC"
        echo "export JAVA_HOME=$JAVA_HOME_PATH" >> "$BASHRC"
        NEED_SOURCE=true
    else
        info "JAVA_HOME 已配置，跳过"
    fi

    # ANDROID_HOME
    if ! grep -q "ANDROID_HOME" "$BASHRC" 2>/dev/null; then
        info "配置 ANDROID_HOME 环境变量 ..."
        echo "export ANDROID_HOME=$SDK_DIR" >> "$BASHRC"
        echo "export PATH=\$PATH:\$ANDROID_HOME/cmdline-tools/latest/bin" >> "$BASHRC"
        echo "export PATH=\$PATH:\$ANDROID_HOME/platform-tools" >> "$BASHRC"
        NEED_SOURCE=true
    else
        info "ANDROID_HOME 已配置，跳过"
    fi

    # 当前会话也生效
    export JAVA_HOME="$JAVA_HOME_PATH"
    export ANDROID_HOME="$SDK_DIR"
    export PATH="$PATH:$SDK_DIR/cmdline-tools/latest/bin:$SDK_DIR/platform-tools"

    if [[ "$NEED_SOURCE" == true ]]; then
        info "环境变量已写入 ~/.bashrc，新终端将自动生效"
    fi
}

# ============================================================
# 5. 构建验证
# ============================================================
build_project() {
    local PROJECT_DIR="/mnt/d/wjh/project/android"

    if [[ ! -d "$PROJECT_DIR" ]]; then
        warn "项目目录不存在: $PROJECT_DIR，跳过构建"
        return
    fi

    info "开始构建项目 ..."
    cd "$PROJECT_DIR"
    chmod +x gradlew

    # 设置环境变量用于构建
    export JAVA_HOME="${JAVA_HOME:-$(dirname $(dirname $(readlink -f $(which java))))}"
    export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"

    ./gradlew assembleDebug --no-daemon 2>&1 | tail -30

    if [[ ${PIPESTATUS[0]} -eq 0 ]]; then
        echo ""
        info "==========================================="
        info "  🎉 构建成功！"
        info "==========================================="
        info "APK 路径: $PROJECT_DIR/app/build/outputs/apk/debug/"
    else
        echo ""
        error "构建失败，请检查上方错误信息"
    fi
}

# ============================================================
# 主流程
# ============================================================
main() {
    echo ""
    echo "======================================================"
    echo "  SambaSyncTool Android 开发环境安装脚本"
    echo "======================================================"
    echo ""

    info "步骤 1/4: 安装 JDK 17"
    install_jdk

    info "步骤 2/4: 安装 Android SDK"
    install_android_sdk

    info "步骤 3/4: 安装 SDK 组件"
    install_sdk_components

    info "步骤 4/4: 配置环境变量"
    configure_env

    echo ""
    info "环境安装完成！"
    echo ""
    read -p "是否立即执行构建验证？(y/n) " -n 1 -r
    echo ""
    if [[ $REPLY =~ ^[Yy]$ ]]; then
        build_project
    else
        info "跳过构建。稍后可手动运行: cd /mnt/d/wjh/project/android && ./gradlew assembleDebug"
    fi
}

main
