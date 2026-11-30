package com.zhikeban.bishe.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * AI 消息实体（`TB-19`，`ai_message`）。
 *
 * <p>★ {@code citations} 落库为 **JSON 文本**（库里是 {@code JSON} 列），内容与
 * `RagDtos.CitationView` 的数组同构；读出来再反序列化，不在实体层做类型体操。
 *
 * <p>★ {@code cache_hit} / {@code useful_flag} 保留表结构，本实现暂不产生。
 */
@TableName("`ai_message`")
public class AiMessage {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField("chat_id")
    private Long chatId;

    /** 角色：{@code user} / {@code assistant}。 */
    private String role;

    private String content;

    private String citations;

    private Integer tokens;

    private BigDecimal cost;

    @TableField("cache_hit")
    private Integer cacheHit;

    @TableField("useful_flag")
    private Integer usefulFlag;

    @TableField("created_at")
    private LocalDateTime createdAt;

    @TableLogic
    private Integer deleted;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getChatId() {
        return chatId;
    }

    public void setChatId(Long chatId) {
        this.chatId = chatId;
    }

    public String getRole() {
        return role;
    }

    public void setRole(String role) {
        this.role = role;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public String getCitations() {
        return citations;
    }

    public void setCitations(String citations) {
        this.citations = citations;
    }

    public Integer getTokens() {
        return tokens;
    }

    public void setTokens(Integer tokens) {
        this.tokens = tokens;
    }

    public BigDecimal getCost() {
        return cost;
    }

    public void setCost(BigDecimal cost) {
        this.cost = cost;
    }

    public Integer getCacheHit() {
        return cacheHit;
    }

    public void setCacheHit(Integer cacheHit) {
        this.cacheHit = cacheHit;
    }

    public Integer getUsefulFlag() {
        return usefulFlag;
    }

    public void setUsefulFlag(Integer usefulFlag) {
        this.usefulFlag = usefulFlag;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public Integer getDeleted() {
        return deleted;
    }

    public void setDeleted(Integer deleted) {
        this.deleted = deleted;
    }
}
