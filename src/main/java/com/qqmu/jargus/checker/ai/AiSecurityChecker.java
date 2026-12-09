package com.qqmu.jargus.checker.ai;

import com.qqmu.jargus.checker.CheckContext;
import com.qqmu.jargus.checker.CheckIssue;
import com.qqmu.jargus.checker.CheckerType;
import com.qqmu.jargus.service.AiReviewService;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * AI 安全评审检查器
 *
 * 使用 AI 深度分析代码中的安全漏洞，
 * 包括：注入攻击、敏感信息泄露、权限问题、加密问题等。
 */
@Component
public class AiSecurityChecker extends AbstractAiChecker {

    public AiSecurityChecker(AiReviewService aiReviewService) {
        super(aiReviewService);
    }

    @Override
    public CheckerType getCheckerType() {
        return CheckerType.AI_SECURITY;
    }

    @Override
    public List<CheckIssue> check(CheckContext context) {
        // 单独调用入口（扫描主链路走合并评审）：按本维度执行一次合并评审
        return safeCheck(context, ctx -> aiReviewService.combinedReview(ctx, List.of("security")));
    }
}
