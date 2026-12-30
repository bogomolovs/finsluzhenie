package ru.finsluzhenie.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import ru.finsluzhenie.service.CategoryService;
import ru.finsluzhenie.service.TransactionService;

import java.util.Map;

/**
 * REST-контроллер управления двухуровневыми справочниками категорий
 * расходов (/api/categories/...) и приходов (/api/income-categories/...).
 */
@RestController
public class CategoryController {

    private final CategoryService categoryService;
    private final TransactionService transactionService;

    public CategoryController(CategoryService categoryService,
                              TransactionService transactionService) {
        this.categoryService = categoryService;
        this.transactionService = transactionService;
    }

    // ==================== СПРАВОЧНИК КАТЕГОРИЙ И ПОДКАТЕГОРИЙ РАСХОДОВ ====================

    @PostMapping("/api/categories/add")
    public ResponseEntity<?> addExpenseCategoryOrSub(@RequestParam String name,
                                                     @RequestParam(required = false) Long parentId) {
        try {
            categoryService.addExpenseCategoryOrSub(name, parentId);
            return ResponseEntity.ok(buildExpenseCategoriesResponse("Запись «" + name.trim() + "» добавлена."));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/api/categories/edit/{id}")
    public ResponseEntity<?> editExpenseCategoryOrSub(@PathVariable Long id,
                                                      @RequestParam String name) {
        try {
            categoryService.editExpenseCategory(id, name);
            return ResponseEntity.ok(buildExpenseCategoriesResponse("Название обновлено на «" + name.trim() + "»."));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/api/categories/delete/{id}")
    public ResponseEntity<?> deleteExpenseCategoryOrSub(@PathVariable Long id) {
        try {
            categoryService.deleteExpenseCategory(id);
            return ResponseEntity.ok(buildExpenseCategoriesResponse("Запись удалена."));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/api/categories/move/{id}")
    public ResponseEntity<?> moveExpenseSubCategory(@PathVariable Long id,
                                                    @RequestParam Long targetParentId) {
        try {
            categoryService.moveSubCategoryForCurrentYear(id, targetParentId);
            return ResponseEntity.ok(buildExpenseCategoriesResponse("Подкатегория перенесена для операций текущего года."));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    private Map<String, Object> buildExpenseCategoriesResponse(String message) {
        return Map.of(
                "message", message,
                "categories", categoryService.getActiveRootExpenseCategories(),
                "subCategories", categoryService.getActiveSubCategories(),
                "usedIds", transactionService.getJournalMetadata().usedExpenseCategoryIds()
        );
    }

    // ==================== СПРАВОЧНИК КАТЕГОРИЙ И ПОДКАТЕГОРИЙ ПРИХОДОВ ====================

    @PostMapping("/api/income-categories/add")
    public ResponseEntity<?> addIncomeCategoryOrSub(@RequestParam String name,
                                                    @RequestParam(required = false) Long parentId) {
        try {
            categoryService.addIncomeCategoryOrSub(name, parentId);
            return ResponseEntity.ok(buildIncomeCategoriesResponse("Запись «" + name.trim() + "» добавлена."));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/api/income-categories/edit/{id}")
    public ResponseEntity<?> editIncomeCategoryOrSub(@PathVariable Long id,
                                                     @RequestParam String name) {
        try {
            categoryService.editIncomeCategory(id, name);
            return ResponseEntity.ok(buildIncomeCategoriesResponse("Название обновлено на «" + name.trim() + "»."));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/api/income-categories/delete/{id}")
    public ResponseEntity<?> deleteIncomeCategoryOrSub(@PathVariable Long id) {
        try {
            categoryService.deleteIncomeCategory(id);
            return ResponseEntity.ok(buildIncomeCategoriesResponse("Запись удалена."));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    private Map<String, Object> buildIncomeCategoriesResponse(String message) {
        return Map.of(
                "message", message,
                "categories", categoryService.getActiveRootIncomeCategories(),
                "subCategories", categoryService.getActiveIncomeSubCategories(),
                "usedIds", transactionService.getJournalMetadata().usedIncomeCategoryIds()
        );
    }
}
