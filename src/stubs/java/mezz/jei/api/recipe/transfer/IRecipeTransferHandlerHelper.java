package mezz.jei.api.recipe.transfer;

/**
 * JEI 编译期空桩（仅用于 {@code compileStubs}，不会打进插件 jar）。
 */
public interface IRecipeTransferHandlerHelper {
    boolean recipeTransferHasServerSupport();
}
